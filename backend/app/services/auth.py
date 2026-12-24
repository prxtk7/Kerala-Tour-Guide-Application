"""Authentication service: registration, login, refresh rotation, logout, revocation.

TECHNICAL_DESIGN §C2.2, §C4, ADR-010. Route handlers stay thin; every function here
either commits a complete unit of work or leaves the session for the caller's
rollback (``app.db.session.get_db`` rolls back on any exception).

Refresh-token rotation is a single conditional ``UPDATE … WHERE revoked_at IS NULL``
(the "claim"). Exactly one request can claim a given token: the database serialises
concurrent writers, and a second claimant finds the row already revoked. A claimant
that finds the token already revoked treats it as reuse and revokes the whole family.
"""

import logging
import uuid
from dataclasses import dataclass
from datetime import datetime, timedelta

from fastapi import status
from sqlalchemy import select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.core.config import Settings
from app.core.errors import ApiError
from app.core.security import (
    AccessTokenExpired,
    AccessTokenInvalid,
    create_access_token,
    decode_access_token,
    dummy_verify,
    generate_refresh_token,
    hash_password,
    hash_refresh_token,
    password_needs_rehash,
    verify_password,
)
from app.db.models import RefreshToken, User
from app.db.types import utc_now

logger = logging.getLogger(__name__)

_BEARER = {"WWW-Authenticate": "Bearer"}


def _invalid_credentials() -> ApiError:
    return ApiError(
        status.HTTP_401_UNAUTHORIZED, "INVALID_CREDENTIALS", "Email or password is incorrect."
    )


def _invalid_refresh_token() -> ApiError:
    return ApiError(
        status.HTTP_401_UNAUTHORIZED, "REFRESH_TOKEN_INVALID", "Refresh token is not valid."
    )


def token_missing() -> ApiError:
    return ApiError(
        status.HTTP_401_UNAUTHORIZED, "TOKEN_MISSING", "Authentication required.", headers=_BEARER
    )


def token_invalid() -> ApiError:
    return ApiError(
        status.HTTP_401_UNAUTHORIZED, "TOKEN_INVALID", "Access token is not valid.", headers=_BEARER
    )


def token_expired() -> ApiError:
    return ApiError(
        status.HTTP_401_UNAUTHORIZED, "TOKEN_EXPIRED", "Access token has expired.", headers=_BEARER
    )


@dataclass(frozen=True, slots=True)
class TokenPair:
    access_token: str
    expires_in: int
    refresh_token: str
    refresh_expires_in: int


# --------------------------------------------------------------------------- issuing


def _issue_tokens(
    session: Session, settings: Settings, user: User, family_id: str, now: datetime
) -> TokenPair:
    """Create an access token and persist a new refresh token (caller commits)."""
    access_ttl = timedelta(minutes=settings.jwt_access_ttl_minutes)
    refresh_ttl = timedelta(days=settings.refresh_ttl_days)
    raw_refresh = generate_refresh_token()
    session.add(
        RefreshToken(
            user_id=user.id,
            token_hash=hash_refresh_token(raw_refresh),
            family_id=family_id,
            created_at=now,
            expires_at=now + refresh_ttl,
        )
    )
    access = create_access_token(
        user_id=user.id,
        token_version=user.token_version,
        secret=settings.jwt_secret_key.get_secret_value(),
        ttl=access_ttl,
        now=now,
    )
    return TokenPair(
        access_token=access,
        expires_in=int(access_ttl.total_seconds()),
        refresh_token=raw_refresh,
        refresh_expires_in=int(refresh_ttl.total_seconds()),
    )


def _new_family() -> str:
    return str(uuid.uuid4())


# --------------------------------------------------------------------------- register / login


def register(
    session: Session, settings: Settings, *, email: str, password: str, display_name: str
) -> tuple[User, TokenPair]:
    """Create an account and start its first session. ``email`` is already normalised."""
    if session.scalar(select(User.id).where(User.email == email)) is not None:
        raise ApiError(
            status.HTTP_409_CONFLICT, "EMAIL_ALREADY_REGISTERED", "Email is already registered."
        )
    now = utc_now()
    user = User(
        email=email,
        password_hash=hash_password(password),
        display_name=display_name,
        created_at=now,
        updated_at=now,
    )
    session.add(user)
    try:
        session.flush()  # assigns user.id; a concurrent duplicate fails here or at commit
        tokens = _issue_tokens(session, settings, user, _new_family(), now)
        session.commit()
    except IntegrityError:
        session.rollback()
        raise ApiError(
            status.HTTP_409_CONFLICT, "EMAIL_ALREADY_REGISTERED", "Email is already registered."
        ) from None
    return user, tokens


def verify_credentials(session: Session, *, email: str | None, password: str) -> User:
    """Return the user for valid credentials; write nothing.

    ``email`` is the canonical address (``app.core.email.canonical_email``) or ``None``
    when the submitted value is not a valid address. Unknown email, invalid email and
    wrong password produce the same error, and the first two still perform one Argon2
    verification so response times do not reveal accounts.
    """
    user = (
        None
        if email is None
        else session.scalars(select(User).where(User.email == email)).one_or_none()
    )
    if user is None:
        dummy_verify(password)
        raise _invalid_credentials()
    if not verify_password(user.password_hash, password):
        raise _invalid_credentials()
    return user


def start_session(session: Session, settings: Settings, user: User, password: str) -> TokenPair:
    """Start a new session (new token family) for verified credentials and commit.

    Also upgrades a password hash created with outdated Argon2 parameters (ADR-011).
    """
    now = utc_now()
    if password_needs_rehash(user.password_hash):
        user.password_hash = hash_password(password)
    tokens = _issue_tokens(session, settings, user, _new_family(), now)
    session.commit()
    return tokens


def login(
    session: Session, settings: Settings, *, email: str | None, password: str
) -> tuple[User, TokenPair]:
    """Verify credentials and start a session (no rate limiting; see ``auth_guard``)."""
    user = verify_credentials(session, email=email, password=password)
    return user, start_session(session, settings, user, password)


# --------------------------------------------------------------------------- refresh


def refresh(session: Session, settings: Settings, raw_token: str) -> TokenPair:
    """Rotate a refresh token: revoke it and issue a new pair in the same family.

    - Valid token: atomically claimed (revoked) and replaced, in one transaction.
    - Already revoked token (reuse, or the loser of a concurrent refresh): the whole
      family is revoked and committed, then 401.
    - Unknown or expired token: 401, nothing changes.
    """
    token_hash = hash_refresh_token(raw_token)
    now = utc_now()

    claimed = session.execute(
        update(RefreshToken)
        .where(
            RefreshToken.token_hash == token_hash,
            RefreshToken.revoked_at.is_(None),
            RefreshToken.expires_at > now,
        )
        .values(revoked_at=now)
        .returning(RefreshToken.user_id, RefreshToken.family_id)
        .execution_options(synchronize_session=False)
    ).one_or_none()

    if claimed is None:
        existing = session.execute(
            select(RefreshToken.user_id, RefreshToken.family_id, RefreshToken.revoked_at).where(
                RefreshToken.token_hash == token_hash
            )
        ).one_or_none()
        if existing is not None and existing.revoked_at is not None:
            revoked = _revoke_family(session, existing.family_id, now)
            session.commit()
            logger.warning(
                "Refresh-token reuse detected for user %s; token family revoked (%d tokens)",
                existing.user_id,
                revoked,
            )
        else:
            session.rollback()
        raise _invalid_refresh_token()

    user = session.get(User, claimed.user_id)
    if user is None:  # unreachable while the FK cascade holds; never issue tokens blindly
        session.rollback()
        raise _invalid_refresh_token()
    tokens = _issue_tokens(session, settings, user, claimed.family_id, now)
    session.commit()
    return tokens


def _revoke_family(session: Session, family_id: str, now: datetime) -> int:
    result = session.execute(
        update(RefreshToken)
        .where(RefreshToken.family_id == family_id, RefreshToken.revoked_at.is_(None))
        .values(revoked_at=now)
        .execution_options(synchronize_session=False)
    )
    return result.rowcount  # type: ignore[attr-defined]


# --------------------------------------------------------------------------- logout / revocation


def logout(session: Session, raw_token: str) -> None:
    """End one session: revoke the presented token's family. Idempotent; never reveals
    whether the token existed."""
    family_id = session.scalar(
        select(RefreshToken.family_id).where(
            RefreshToken.token_hash == hash_refresh_token(raw_token)
        )
    )
    if family_id is not None:
        _revoke_family(session, family_id, utc_now())
        session.commit()
    else:
        session.rollback()


def revoke_all_sessions(session: Session, user_id: int) -> None:
    """End every session of a user (for password change, TECHNICAL_DESIGN §C5.3):
    increment ``token_version`` (invalidates all access tokens) and revoke every
    refresh token, in one transaction."""
    now = utc_now()
    session.execute(
        update(User)
        .where(User.id == user_id)
        .values(token_version=User.token_version + 1, updated_at=now)
        .execution_options(synchronize_session=False)
    )
    session.execute(
        update(RefreshToken)
        .where(RefreshToken.user_id == user_id, RefreshToken.revoked_at.is_(None))
        .values(revoked_at=now)
        .execution_options(synchronize_session=False)
    )
    session.commit()
    session.expire_all()


# --------------------------------------------------------------------------- access tokens


def authenticate(session: Session, settings: Settings, access_token: str) -> User:
    """Resolve the user for a bearer token, or raise TOKEN_EXPIRED / TOKEN_INVALID."""
    try:
        claims = decode_access_token(
            access_token, secret=settings.jwt_secret_key.get_secret_value()
        )
    except AccessTokenExpired:
        raise token_expired() from None
    except AccessTokenInvalid:
        raise token_invalid() from None

    user = session.get(User, claims.user_id)
    if user is None or user.token_version != claims.token_version:
        raise token_invalid()
    return user
