"""Authentication API and service: security properties and failure modes.

All accounts and credentials are synthetic test values.
"""

import threading
from datetime import timedelta
from pathlib import Path
from typing import Any

import jwt
import pytest
from argon2 import PasswordHasher
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import func, select, text, update
from sqlalchemy.orm import Session

from app.core import security
from app.core.config import Settings
from app.core.errors import ApiError
from app.core.security import hash_refresh_token
from app.db.models import RefreshToken, User
from app.db.session import create_db_engine, create_session_factory
from app.db.types import utc_now
from app.main import create_app
from app.services import auth as auth_service
from tests.conftest import TEST_JWT_SECRET

API = "/api/v1"
PASSWORD = "correct-horse-battery"


def register(client: TestClient, email: str = "asha@example.com", **extra: Any) -> dict[str, Any]:
    body = {"email": email, "password": PASSWORD, "display_name": "Asha", **extra}
    response = client.post(f"{API}/auth/register", json=body)
    assert response.status_code == 201, response.text
    return response.json()


def login(client: TestClient, email: str = "asha@example.com", password: str = PASSWORD) -> Any:
    return client.post(f"{API}/auth/login", json={"email": email, "password": password})


def me(client: TestClient, access_token: str) -> Any:
    return client.get(f"{API}/users/me", headers={"Authorization": f"Bearer {access_token}"})


def do_refresh(client: TestClient, refresh_token: str) -> Any:
    return client.post(f"{API}/auth/refresh", json={"refresh_token": refresh_token})


def error_code(response: Any) -> str:
    return response.json()["error"]["code"]


def db(app: FastAPI) -> Session:
    return app.state.session_factory()


def tokens_of(app: FastAPI, email: str = "asha@example.com") -> list[RefreshToken]:
    with db(app) as session:
        return list(
            session.scalars(
                select(RefreshToken).join(User).where(User.email == email).order_by(RefreshToken.id)
            )
        )


# =========================================================================== registration


def test_register_creates_account_and_session(client: TestClient, app: FastAPI) -> None:
    body = register(client, " Asha@Example.COM ")
    user, tokens = body["user"], body["tokens"]
    assert user["email"] == "asha@example.com"  # trimmed and lower-cased
    assert user["display_name"] == "Asha"
    assert user["questionnaire_completed"] is False
    assert user["created_at"].endswith("Z")
    assert tokens["token_type"] == "bearer"
    assert tokens["expires_in"] == 1800
    assert tokens["refresh_expires_in"] == 30 * 86400
    assert me(client, tokens["access_token"]).json()["id"] == user["id"]

    with db(app) as session:
        stored = session.scalars(select(User)).one()
        assert stored.password_hash.startswith("$argon2id$")
        assert PASSWORD not in stored.password_hash
        assert stored.token_version == 0
        (token_row,) = session.scalars(select(RefreshToken)).all()
        assert token_row.token_hash == hash_refresh_token(tokens["refresh_token"])
        assert token_row.revoked_at is None
        assert token_row.expires_at - token_row.created_at == timedelta(days=30)


def test_raw_password_and_refresh_token_never_reach_the_database_files(
    client: TestClient, settings: Settings
) -> None:
    tokens = register(client)["tokens"]
    database = Path(settings.database_url.removeprefix("sqlite:///"))
    content = b"".join(
        path.read_bytes() for path in (database, Path(f"{database}-wal")) if path.exists()
    )
    assert PASSWORD.encode() not in content
    assert tokens["refresh_token"].encode() not in content
    assert hash_refresh_token(tokens["refresh_token"]).encode() in content  # only the hash


def test_duplicate_registration_is_rejected_case_insensitively(
    client: TestClient, app: FastAPI
) -> None:
    register(client, "asha@example.com")
    for variant in ("asha@example.com", "ASHA@example.com", "  asha@EXAMPLE.com "):
        response = client.post(
            f"{API}/auth/register",
            json={"email": variant, "password": "another-password-1", "display_name": "Other"},
        )
        assert response.status_code == 409
        assert error_code(response) == "EMAIL_ALREADY_REGISTERED"
    with db(app) as session:
        assert session.scalar(select(func.count()).select_from(User)) == 1
        assert session.scalar(select(func.count()).select_from(RefreshToken)) == 1


@pytest.mark.parametrize(
    ("body", "field"),
    [
        ({"email": "not-an-email", "password": PASSWORD, "display_name": "A"}, "email"),
        ({"email": "a@example.com", "password": "short", "display_name": "A"}, "password"),
        ({"email": "a@example.com", "password": "x" * 129, "display_name": "A"}, "password"),
        ({"email": "a@example.com", "password": PASSWORD, "display_name": "   "}, "display_name"),
        ({"email": "a@example.com", "password": PASSWORD, "display_name": "x" * 61}, "display_name"),
        ({"email": "a@example.com", "password": PASSWORD, "display_name": "Bad\x07Name"}, "display_name"),
        ({"email": "Long.Address@example.com", "password": "long.address@example.com", "display_name": "A"}, None),
        ({"email": "a@example.com", "password": PASSWORD}, "display_name"),
        ({"email": "a@example.com", "password": PASSWORD, "display_name": "A", "is_admin": True}, "is_admin"),
        ({"email": ("x" * 250) + "@example.com", "password": PASSWORD, "display_name": "A"}, "email"),
    ],
    ids=[
        "bad-email", "short-password", "long-password", "blank-name", "long-name",
        "control-char-name", "password-equals-email", "missing-field", "unknown-field", "long-email",
    ],
)
def test_invalid_registration_is_rejected_and_creates_nothing(
    client: TestClient, app: FastAPI, body: dict[str, Any], field: str | None
) -> None:
    response = client.post(f"{API}/auth/register", json=body)
    assert response.status_code == 422
    error = response.json()["error"]
    assert error["code"] == "VALIDATION_ERROR"
    if field is not None:
        assert field in {detail["field"] for detail in error["details"]}
    assert body.get("password", "") not in str(error) or not body.get("password")
    with db(app) as session:
        assert session.scalar(select(func.count()).select_from(User)) == 0


def test_malformed_json_is_400(client: TestClient) -> None:
    response = client.post(
        f"{API}/auth/register", content=b"{not json", headers={"Content-Type": "application/json"}
    )
    assert response.status_code == 400
    assert error_code(response) == "MALFORMED_REQUEST"


# =========================================================================== login


def test_login_succeeds_and_starts_a_new_session_family(client: TestClient, app: FastAPI) -> None:
    register(client)
    first, second = login(client), login(client)
    assert first.status_code == second.status_code == 200
    assert me(client, first.json()["tokens"]["access_token"]).status_code == 200
    families = {token.family_id for token in tokens_of(app)}
    assert len(families) == 3  # registration + two logins: independent sessions


def test_login_email_is_case_insensitive(client: TestClient) -> None:
    register(client)
    assert login(client, "  ASHA@example.COM").status_code == 200


def test_wrong_password_and_unknown_account_are_indistinguishable(
    client: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    register(client)
    calls: list[str] = []
    real_dummy = security.dummy_verify
    monkeypatch.setattr(auth_service, "dummy_verify", lambda pw: (calls.append(pw), real_dummy(pw)))

    wrong = login(client, password="wrong-password-123")
    unknown = login(client, email="nobody@example.com")

    for response in (wrong, unknown):
        assert response.status_code == 401
        assert error_code(response) == "INVALID_CREDENTIALS"
    strip = lambda r: {k: v for k, v in r.json()["error"].items() if k != "request_id"}  # noqa: E731
    assert strip(wrong) == strip(unknown)
    assert calls == [PASSWORD]  # an Argon2 verification also runs for the unknown email


def test_failed_logins_issue_no_tokens(client: TestClient, app: FastAPI) -> None:
    register(client)
    login(client, password="wrong-password-123")
    assert len(tokens_of(app)) == 1


def test_login_upgrades_outdated_password_hash(client: TestClient, app: FastAPI) -> None:
    register(client)
    weaker = PasswordHasher(time_cost=1, memory_cost=512, parallelism=1).hash(PASSWORD)
    with db(app) as session:
        session.execute(update(User).values(password_hash=weaker))
        session.commit()
    assert login(client).status_code == 200
    with db(app) as session:
        upgraded = session.scalars(select(User.password_hash)).one()
    assert upgraded != weaker
    assert not security.password_needs_rehash(upgraded)


# =========================================================================== access tokens


def test_protected_endpoint_requires_authentication(client: TestClient) -> None:
    response = client.get(f"{API}/users/me")
    assert response.status_code == 401
    assert error_code(response) == "TOKEN_MISSING"
    assert response.headers["WWW-Authenticate"] == "Bearer"


@pytest.mark.parametrize("header", ["Basic dXNlcjpwYXNz", "Bearer", "Bearer ", "Token abc"])
def test_malformed_authorization_header_is_invalid(client: TestClient, header: str) -> None:
    response = client.get(f"{API}/users/me", headers={"Authorization": header})
    assert response.status_code == 401
    assert error_code(response) == "TOKEN_INVALID"


def test_protected_endpoint_returns_only_the_token_owner(client: TestClient) -> None:
    alice = register(client, "alice@example.com")
    bob = register(client, "bob@example.com")
    assert me(client, alice["tokens"]["access_token"]).json()["email"] == "alice@example.com"
    assert me(client, bob["tokens"]["access_token"]).json()["email"] == "bob@example.com"


def _signed(claims: dict[str, Any], key: str = TEST_JWT_SECRET, algorithm: str = "HS256") -> str:
    return jwt.encode(claims, key, algorithm=algorithm)


def _claims(user_id: int, **overrides: Any) -> dict[str, Any]:
    now = int(utc_now().timestamp())
    claims = {"sub": str(user_id), "iat": now, "exp": now + 600, "ver": 0, "type": "access"}
    claims.update(overrides)
    return {k: v for k, v in claims.items() if v is not None}


def test_expired_access_token_is_rejected_as_expired(client: TestClient) -> None:
    user_id = register(client)["user"]["id"]
    now = int(utc_now().timestamp())
    response = me(client, _signed(_claims(user_id, iat=now - 3600, exp=now - 60)))
    assert response.status_code == 401
    assert error_code(response) == "TOKEN_EXPIRED"


@pytest.mark.parametrize(
    "make_token",
    [
        lambda uid: _signed(_claims(uid), key="another-secret-of-sufficient-length-123"),
        lambda uid: _signed(_claims(uid), algorithm="HS512"),
        lambda uid: jwt.encode(_claims(uid), None, algorithm="none"),  # type: ignore[arg-type]
        lambda uid: _signed(_claims(uid, type="refresh")),
        lambda uid: _signed(_claims(uid, ver=None)),
        lambda uid: _signed(_claims(uid, sub=None)),
        lambda uid: _signed(_claims(uid, exp=None)),
        lambda uid: _signed(_claims(uid, sub="not-a-number")),
        lambda uid: _signed(_claims(uid + 1000)),  # well-formed, unknown user
        lambda uid: "not.a.jwt",
    ],
    ids=[
        "wrong-key", "wrong-algorithm", "alg-none", "wrong-type", "missing-ver", "missing-sub",
        "missing-exp", "non-numeric-sub", "unknown-user", "garbage",
    ],
)
def test_invalid_access_tokens_are_rejected(client: TestClient, make_token: Any) -> None:
    user_id = register(client)["user"]["id"]
    response = me(client, make_token(user_id))
    assert response.status_code == 401
    assert error_code(response) == "TOKEN_INVALID"


def test_token_for_deleted_user_is_rejected(client: TestClient, app: FastAPI) -> None:
    access = register(client)["tokens"]["access_token"]
    with db(app) as session:
        session.execute(text("DELETE FROM users"))
        session.commit()
    assert error_code(me(client, access)) == "TOKEN_INVALID"


def test_identity_is_never_taken_from_the_request(client: TestClient) -> None:
    alice = register(client, "alice@example.com")
    bob_id = register(client, "bob@example.com")["user"]["id"]
    response = client.get(
        f"{API}/users/me",
        params={"user_id": bob_id},
        headers={"Authorization": f"Bearer {alice['tokens']['access_token']}", "X-User-Id": str(bob_id)},
    )
    assert response.json()["email"] == "alice@example.com"


# =========================================================================== token_version


def test_revoke_all_sessions_invalidates_every_access_and_refresh_token(
    client: TestClient, app: FastAPI
) -> None:
    first = register(client)["tokens"]
    second = login(client).json()["tokens"]
    other = register(client, "bob@example.com")["tokens"]
    user_id = me(client, first["access_token"]).json()["id"]

    with db(app) as session:
        auth_service.revoke_all_sessions(session, user_id)

    for tokens in (first, second):
        assert error_code(me(client, tokens["access_token"])) == "TOKEN_INVALID"
        assert error_code(do_refresh(client, tokens["refresh_token"])) == "REFRESH_TOKEN_INVALID"
    assert all(token.revoked_at is not None for token in tokens_of(app))
    # Another user's sessions are untouched.
    assert me(client, other["access_token"]).status_code == 200
    assert do_refresh(client, other["refresh_token"]).status_code == 200
    # A fresh login works and carries the new token_version.
    fresh = login(client).json()["tokens"]["access_token"]
    assert jwt.decode(fresh, TEST_JWT_SECRET, algorithms=["HS256"])["ver"] == 1
    assert me(client, fresh).status_code == 200


# =========================================================================== refresh rotation


def test_refresh_rotates_tokens_within_the_same_family(client: TestClient, app: FastAPI) -> None:
    original = register(client)["tokens"]
    response = do_refresh(client, original["refresh_token"])
    assert response.status_code == 200
    rotated = response.json()["tokens"]
    assert rotated["refresh_token"] != original["refresh_token"]
    assert me(client, rotated["access_token"]).status_code == 200

    old_row, new_row = tokens_of(app)
    assert old_row.revoked_at is not None
    assert new_row.revoked_at is None
    assert old_row.family_id == new_row.family_id
    assert new_row.token_hash == hash_refresh_token(rotated["refresh_token"])


def test_reusing_a_rotated_token_revokes_the_whole_family(client: TestClient, app: FastAPI) -> None:
    original = register(client)["tokens"]
    other_session = login(client).json()["tokens"]
    rotated = do_refresh(client, original["refresh_token"]).json()["tokens"]

    reuse = do_refresh(client, original["refresh_token"])
    assert reuse.status_code == 401
    assert error_code(reuse) == "REFRESH_TOKEN_INVALID"

    # The legitimate successor is now revoked too (the family is compromised) ...
    assert error_code(do_refresh(client, rotated["refresh_token"])) == "REFRESH_TOKEN_INVALID"
    # ... but an independent session of the same user is not.
    assert do_refresh(client, other_session["refresh_token"]).status_code == 200
    families: dict[str, set[bool]] = {}
    for token in tokens_of(app):
        families.setdefault(token.family_id, set()).add(token.revoked_at is None)
    assert sorted(families.values(), key=len) == [{False}, {False, True}]


@pytest.mark.parametrize("token", ["unknown-token-value", "x" * 256])
def test_unknown_refresh_token_is_rejected_without_side_effects(
    client: TestClient, app: FastAPI, token: str
) -> None:
    register(client)
    response = do_refresh(client, token)
    assert response.status_code == 401
    assert error_code(response) == "REFRESH_TOKEN_INVALID"
    assert [t.revoked_at for t in tokens_of(app)] == [None]


def test_oversized_refresh_token_is_a_validation_error(client: TestClient) -> None:
    response = do_refresh(client, "x" * 257)
    assert response.status_code == 422


def test_expired_refresh_token_is_rejected_without_revoking_the_family(
    client: TestClient, app: FastAPI
) -> None:
    tokens = register(client)["tokens"]
    with db(app) as session:
        now = utc_now()
        session.execute(
            update(RefreshToken).values(
                created_at=now - timedelta(days=31), expires_at=now - timedelta(seconds=1)
            )
        )
        session.commit()
    assert error_code(do_refresh(client, tokens["refresh_token"])) == "REFRESH_TOKEN_INVALID"
    assert [t.revoked_at for t in tokens_of(app)] == [None]


def test_failed_rotation_rolls_back_completely(
    settings: Settings, monkeypatch: pytest.MonkeyPatch
) -> None:
    """A failure after the claim must not leave the old token revoked or a new one stored."""
    app = create_app(settings)
    with TestClient(app, raise_server_exceptions=False) as client:
        tokens = register(client)["tokens"]

        def explode(**_: Any) -> str:
            raise RuntimeError("simulated failure while issuing tokens")

        monkeypatch.setattr(auth_service, "create_access_token", explode)
        response = do_refresh(client, tokens["refresh_token"])
        assert response.status_code == 500
        assert error_code(response) == "INTERNAL_ERROR"
        assert "simulated" not in response.text
        rows = tokens_of(app)
        assert len(rows) == 1 and rows[0].revoked_at is None

        monkeypatch.undo()
        assert do_refresh(client, tokens["refresh_token"]).status_code == 200


def test_failed_registration_rolls_back_completely(
    settings: Settings, monkeypatch: pytest.MonkeyPatch
) -> None:
    app = create_app(settings)
    with TestClient(app, raise_server_exceptions=False) as client:
        monkeypatch.setattr(
            auth_service, "create_access_token", lambda **_: (_ for _ in ()).throw(RuntimeError())
        )
        response = client.post(
            f"{API}/auth/register",
            json={"email": "asha@example.com", "password": PASSWORD, "display_name": "Asha"},
        )
        assert response.status_code == 500
        with db(app) as session:
            assert session.scalar(select(func.count()).select_from(User)) == 0
            assert session.scalar(select(func.count()).select_from(RefreshToken)) == 0


# =========================================================================== concurrency


@pytest.mark.parametrize("workers", [2, 8])
def test_concurrent_refreshes_rotate_at_most_once(settings: Settings, workers: int) -> None:
    """Parallel refreshes with one token, each in its own connection and transaction."""
    engine = create_db_engine(settings.database_url)
    factory = create_session_factory(engine)
    try:
        with factory() as session:
            _, tokens = auth_service.register(
                session, settings, email="asha@example.com", password=PASSWORD, display_name="Asha"
            )

        barrier = threading.Barrier(workers)
        outcomes: list[str] = []
        lock = threading.Lock()

        def attempt() -> None:
            with factory() as session:
                barrier.wait()
                try:
                    auth_service.refresh(session, settings, tokens.refresh_token)
                    result = "rotated"
                except ApiError as exc:
                    result = exc.code
                with lock:
                    outcomes.append(result)

        threads = [threading.Thread(target=attempt) for _ in range(workers)]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join(timeout=30)

        assert sorted(outcomes) == ["REFRESH_TOKEN_INVALID"] * (workers - 1) + ["rotated"]
        with factory() as session:
            rows = list(session.scalars(select(RefreshToken)))
        # Exactly one successor was created; no partial records.
        assert len(rows) == 2
        assert len({row.family_id for row in rows}) == 1
        # The losers presented an already-rotated token, so the family is revoked (§C2.2).
        assert all(row.revoked_at is not None for row in rows)
    finally:
        engine.dispose()


# =========================================================================== logout


def test_logout_ends_only_that_session(client: TestClient, app: FastAPI) -> None:
    phone = register(client)["tokens"]
    tablet = login(client).json()["tokens"]

    response = client.post(f"{API}/auth/logout", json={"refresh_token": phone["refresh_token"]})
    assert response.status_code == 204
    assert response.content == b""

    assert error_code(do_refresh(client, phone["refresh_token"])) == "REFRESH_TOKEN_INVALID"
    assert do_refresh(client, tablet["refresh_token"]).status_code == 200


def test_logout_after_rotation_revokes_the_current_token(client: TestClient) -> None:
    original = register(client)["tokens"]
    rotated = do_refresh(client, original["refresh_token"]).json()["tokens"]
    client.post(f"{API}/auth/logout", json={"refresh_token": rotated["refresh_token"]})
    assert error_code(do_refresh(client, rotated["refresh_token"])) == "REFRESH_TOKEN_INVALID"


@pytest.mark.parametrize("token", ["never-issued", "repeat"])
def test_logout_is_idempotent_and_reveals_nothing(client: TestClient, token: str) -> None:
    tokens = register(client)["tokens"]
    value = tokens["refresh_token"] if token == "repeat" else token
    for _ in range(2):
        response = client.post(f"{API}/auth/logout", json={"refresh_token": value})
        assert response.status_code == 204


def test_logout_does_not_require_an_access_token(client: TestClient) -> None:
    tokens = register(client)["tokens"]
    response = client.post(
        f"{API}/auth/logout",
        json={"refresh_token": tokens["refresh_token"]},
        headers={"Authorization": "Bearer expired-or-garbage"},
    )
    assert response.status_code == 204


# =========================================================================== error envelope


def test_unknown_route_uses_error_envelope_with_request_id(client: TestClient) -> None:
    response = client.get(f"{API}/does-not-exist")
    assert response.status_code == 404
    error = response.json()["error"]
    assert error["code"] == "NOT_FOUND"
    assert error["request_id"] == response.headers["X-Request-ID"]


def test_request_id_is_generated_server_side(client: TestClient) -> None:
    response = client.get(f"{API}/users/me", headers={"X-Request-ID": "attacker-chosen"})
    assert response.headers["X-Request-ID"] != "attacker-chosen"
    assert response.json()["error"]["request_id"] == response.headers["X-Request-ID"]


def test_health_is_unchanged_and_exempt_from_the_envelope(client: TestClient) -> None:
    response = client.get(f"{API}/health")
    assert response.json() == {"status": "ok", "database": "ok", "version": "0.1.0"}
