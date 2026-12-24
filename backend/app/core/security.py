"""Password hashing, access-token (JWT) and refresh-token primitives.

Pure functions with no database access; the auth service composes them.
TECHNICAL_DESIGN §C2.2, ADR-010 (tokens), ADR-011 (Argon2id).
"""

import hashlib
import secrets
import threading
from collections.abc import Iterator
from contextlib import contextmanager
from dataclasses import dataclass
from datetime import datetime, timedelta

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError
from fastapi import status

from app.core.errors import ApiError

# --------------------------------------------------------------------------- passwords

# argon2-cffi defaults: Argon2id, RFC 9106 "low memory" profile (t=3, m=64 MiB, p=4).
PASSWORD_HASHER = PasswordHasher()

_dummy_hash: str | None = None

# Each Argon2 operation allocates ~64 MiB; sync endpoints run on up to 40 threads.
# A bounded semaphore caps concurrent hash/verify work per process (configured at
# application start-up from PASSWORD_HASH_CONCURRENCY / PASSWORD_HASH_WAIT_SECONDS).
_hash_slots = threading.BoundedSemaphore(4)
_hash_wait_seconds = 2.0
# Per-thread nesting depth: a thread already holding a slot (e.g. the guarded login,
# which holds one across rate-limit checks, verification and rehash) does not take a
# second one, so nested hash/verify calls cannot deadlock at concurrency 1.
_slot_state = threading.local()


class PasswordHashingBusy(ApiError):
    """No hashing capacity became free within the configured wait. Never a silent skip."""

    def __init__(self) -> None:
        super().__init__(
            status.HTTP_503_SERVICE_UNAVAILABLE,
            "SERVICE_BUSY",
            "The service is busy. Try again shortly.",
            headers={"Retry-After": "1"},
        )


def configure_password_hashing(*, concurrency: int, wait_seconds: float) -> None:
    """Set the per-process limit on concurrent Argon2 operations."""
    global _hash_slots, _hash_wait_seconds
    _hash_slots = threading.BoundedSemaphore(concurrency)
    _hash_wait_seconds = wait_seconds


@contextmanager
def password_hashing_slot() -> Iterator[None]:
    """Hold one Argon2 slot for the block (reentrant within a thread).

    Raises ``PasswordHashingBusy`` (503) if no slot frees up within the configured
    wait. The permit is always released, even if the block raises.
    """
    depth = getattr(_slot_state, "depth", 0)
    if depth:
        _slot_state.depth = depth + 1
        try:
            yield
        finally:
            _slot_state.depth = depth
        return

    slots = _hash_slots  # release the same semaphore even if reconfigured meanwhile
    if not slots.acquire(timeout=_hash_wait_seconds):
        raise PasswordHashingBusy()
    _slot_state.depth = 1
    try:
        yield
    finally:
        _slot_state.depth = 0
        slots.release()


def hash_password(password: str) -> str:
    """Return an Argon2id encoded hash (salt and parameters included)."""
    with password_hashing_slot():
        return PASSWORD_HASHER.hash(password)


def verify_password(password_hash: str, password: str) -> bool:
    """Constant-time verification. Never raises for a wrong password or a corrupt hash.

    Raises ``PasswordHashingBusy`` (503) if no hashing capacity is available.
    """
    with password_hashing_slot():
        try:
            return PASSWORD_HASHER.verify(password_hash, password)
        except (VerificationError, InvalidHashError):
            return False


def password_needs_rehash(password_hash: str) -> bool:
    """True when the stored hash uses parameters other than the current ones (ADR-011)."""
    try:
        return PASSWORD_HASHER.check_needs_rehash(password_hash)
    except InvalidHashError:
        return True


def prime_dummy_hash() -> None:
    """Compute the dummy hash at start-up so the first unknown-email login is not slower."""
    global _dummy_hash
    if _dummy_hash is None or password_needs_rehash(_dummy_hash):
        _dummy_hash = hash_password(secrets.token_urlsafe(16))


def dummy_verify(password: str) -> None:
    """Spend the same work as a real verification (login with an unknown email)."""
    prime_dummy_hash()  # no-op once primed; recomputes only if hashing parameters changed
    assert _dummy_hash is not None
    verify_password(_dummy_hash, password)


# --------------------------------------------------------------------------- access tokens

JWT_ALGORITHM = "HS256"
ACCESS_TOKEN_TYPE = "access"
REQUIRED_CLAIMS = ["sub", "iat", "exp", "ver", "type"]


class AccessTokenError(Exception):
    """Base class for access-token validation failures."""


class AccessTokenExpired(AccessTokenError):
    """The token is well-formed and correctly signed but has expired."""


class AccessTokenInvalid(AccessTokenError):
    """The token is malformed, wrongly signed, of the wrong type or missing claims."""


@dataclass(frozen=True, slots=True)
class AccessTokenClaims:
    user_id: int
    token_version: int


def create_access_token(
    *, user_id: int, token_version: int, secret: str, ttl: timedelta, now: datetime
) -> str:
    issued_at = int(now.timestamp())
    payload = {
        "sub": str(user_id),
        "iat": issued_at,
        "exp": issued_at + int(ttl.total_seconds()),
        "ver": token_version,
        "type": ACCESS_TOKEN_TYPE,
    }
    return jwt.encode(payload, secret, algorithm=JWT_ALGORITHM)


def decode_access_token(token: str, *, secret: str) -> AccessTokenClaims:
    """Validate signature (HS256 only), expiry, required claims and claim types."""
    try:
        payload = jwt.decode(
            token,
            secret,
            algorithms=[JWT_ALGORITHM],
            options={"require": REQUIRED_CLAIMS, "verify_signature": True, "verify_exp": True},
        )
    except jwt.ExpiredSignatureError as exc:
        raise AccessTokenExpired from exc
    except jwt.InvalidTokenError as exc:
        raise AccessTokenInvalid from exc

    subject, version = payload.get("sub"), payload.get("ver")
    if payload.get("type") != ACCESS_TOKEN_TYPE:
        raise AccessTokenInvalid("wrong token type")
    if not isinstance(subject, str) or not subject.isascii() or not subject.isdigit():
        raise AccessTokenInvalid("malformed subject")
    if not isinstance(version, int) or isinstance(version, bool) or version < 0:
        raise AccessTokenInvalid("malformed token version")
    return AccessTokenClaims(user_id=int(subject), token_version=version)


# --------------------------------------------------------------------------- refresh tokens


def generate_refresh_token() -> str:
    """Opaque 256-bit random token, URL-safe base64 (43 characters)."""
    return secrets.token_urlsafe(32)


def hash_refresh_token(token: str) -> str:
    """SHA-256 hex digest; the only form in which refresh tokens are stored.

    A fast hash is appropriate: the input is a 256-bit random value, not a password.
    """
    return hashlib.sha256(token.encode("utf-8")).hexdigest()
