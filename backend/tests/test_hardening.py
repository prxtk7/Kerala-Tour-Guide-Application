"""Phase 1.3.1 hardening: Argon2 concurrency cap, request-body limit, email
canonicalisation, token cache headers and trusted-proxy handling."""

import threading
import time
from collections.abc import Iterator
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import func, select
from uvicorn.middleware.proxy_headers import ProxyHeadersMiddleware

from app.core import security
from app.core.email import canonical_email, email_rate_limit_key
from app.core.security import PasswordHashingBusy, hash_password, verify_password
from app.db.models import User

API = "/api/v1"
PASSWORD = "correct-horse-battery"


def register(client: TestClient, email: str, password: str = PASSWORD) -> Any:
    return client.post(
        f"{API}/auth/register", json={"email": email, "password": password, "display_name": "T"}
    )


def login(client: TestClient, email: str, password: str = PASSWORD) -> Any:
    return client.post(f"{API}/auth/login", json={"email": email, "password": password})


def user_count(app: FastAPI) -> int:
    with app.state.session_factory() as session:
        return session.scalar(select(func.count()).select_from(User)) or 0


@pytest.fixture
def restore_hashing() -> Iterator[None]:
    yield
    security.configure_password_hashing(concurrency=4, wait_seconds=2.0)


# =========================================================================== Argon2 concurrency


class SlowHasher:
    """Stands in for PasswordHasher; records peak concurrency."""

    def __init__(self, delay: float = 0.15) -> None:
        self.delay = delay
        self.active = 0
        self.peak = 0
        self.lock = threading.Lock()

    def _work(self) -> None:
        with self.lock:
            self.active += 1
            self.peak = max(self.peak, self.active)
        time.sleep(self.delay)
        with self.lock:
            self.active -= 1

    def hash(self, password: str) -> str:
        self._work()
        return "$argon2id$fake"

    def verify(self, stored: str, password: str) -> bool:
        self._work()
        return True


@pytest.mark.parametrize("limit", [1, 4])
def test_concurrent_password_hashing_is_capped(
    monkeypatch: pytest.MonkeyPatch, restore_hashing: None, limit: int
) -> None:
    hasher = SlowHasher()
    monkeypatch.setattr(security, "PASSWORD_HASHER", hasher)
    security.configure_password_hashing(concurrency=limit, wait_seconds=30)
    threads = [
        threading.Thread(target=hash_password if i % 2 else (lambda pw: verify_password("h", pw)), args=("pw",))
        for i in range(12)
    ]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join(timeout=60)
    assert hasher.peak == limit


def test_no_capacity_within_the_wait_raises_busy_and_never_skips(restore_hashing: None) -> None:
    security.configure_password_hashing(concurrency=1, wait_seconds=0.05)
    slots = security._hash_slots
    assert slots.acquire(timeout=1)
    try:
        with pytest.raises(PasswordHashingBusy):
            hash_password("pw-while-busy")
        with pytest.raises(PasswordHashingBusy):  # not a silent False/True
            verify_password(hash_password.__doc__ or "h", "pw")
    finally:
        slots.release()
    assert verify_password(hash_password("pw-after"), "pw-after") is True


def test_permits_are_released_when_hashing_raises(
    monkeypatch: pytest.MonkeyPatch, restore_hashing: None
) -> None:
    class Exploding:
        def hash(self, password: str) -> str:
            raise RuntimeError("hash failure")

        def verify(self, stored: str, password: str) -> bool:
            raise RuntimeError("verify failure")

    monkeypatch.setattr(security, "PASSWORD_HASHER", Exploding())
    security.configure_password_hashing(concurrency=2, wait_seconds=0.05)
    for _ in range(5):
        with pytest.raises(RuntimeError):
            hash_password("x")
        with pytest.raises(RuntimeError):
            verify_password("h", "x")
    slots = security._hash_slots
    assert slots.acquire(blocking=False) and slots.acquire(blocking=False)  # both permits free
    slots.release()
    slots.release()


def test_busy_login_returns_503(client: TestClient, restore_hashing: None) -> None:
    assert register(client, "asha@example.com").status_code == 201
    security.configure_password_hashing(concurrency=1, wait_seconds=0.05)
    slots = security._hash_slots
    assert slots.acquire(timeout=1)
    try:
        response = login(client, "asha@example.com")
    finally:
        slots.release()
    assert response.status_code == 503
    assert response.json()["error"]["code"] == "SERVICE_BUSY"
    assert response.headers["Retry-After"] == "1"
    assert "access_token" not in response.text


def test_dummy_hash_is_precomputed_at_startup(
    app: FastAPI, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(security, "_dummy_hash", None)
    with TestClient(app) as client:
        assert security._dummy_hash is not None  # primed by the lifespan
        hashes: list[str] = []
        real_hash = security.hash_password
        monkeypatch.setattr(
            security, "hash_password", lambda pw: (hashes.append(pw), real_hash(pw))[1]
        )
        assert login(client, "ghost@example.com").status_code == 401
        assert hashes == []  # the unknown-email login did not compute a hash


# =========================================================================== request body


def test_oversized_body_with_content_length_is_rejected_before_parsing(
    client: TestClient, app: FastAPI
) -> None:
    body = b'{"email": "a@example.com", "password": "' + b"x" * 70_000 + b'", "display_name": "A"}'
    response = client.post(
        f"{API}/auth/register", content=body, headers={"Content-Type": "application/json"}
    )
    assert response.status_code == 413
    error = response.json()["error"]
    assert error["code"] == "PAYLOAD_TOO_LARGE"
    assert error["request_id"] == response.headers["X-Request-ID"]
    assert user_count(app) == 0


def test_oversized_chunked_body_without_content_length_is_rejected(client: TestClient) -> None:
    def chunks() -> Iterator[bytes]:
        yield b'{"email": "a@example.com", "password": "'
        for _ in range(20):
            yield b"y" * 8192  # 160 KiB in total, streamed
        yield b'", "display_name": "A"}'

    response = client.post(
        f"{API}/auth/login", content=chunks(), headers={"Content-Type": "application/json"}
    )
    assert response.status_code == 413
    assert response.json()["error"]["code"] == "PAYLOAD_TOO_LARGE"


def test_body_limit_boundary(client: TestClient) -> None:
    def body(total: int) -> bytes:
        prefix, suffix = b'{"refresh_token": "', b'"}'
        return prefix + b"z" * (total - len(prefix) - len(suffix)) + suffix

    at_limit = client.post(
        f"{API}/auth/logout", content=body(65536), headers={"Content-Type": "application/json"}
    )
    over = client.post(
        f"{API}/auth/logout", content=body(65537), headers={"Content-Type": "application/json"}
    )
    assert at_limit.status_code == 422  # read and validated (token too long), not 413
    assert over.status_code == 413


def test_normal_requests_and_health_are_unaffected(client: TestClient) -> None:
    assert register(client, "asha@example.com").status_code == 201
    assert client.get(f"{API}/health").json()["status"] == "ok"


# =========================================================================== email canonicalisation


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("  Asha@Example.COM  ", "asha@example.com"),
        ("José@example.com", "josé@example.com"),  # NFD local part -> NFC
        ("josé@example.com", "josé@example.com"),
        ("user@xn--bcher-kva.com", "user@bücher.com"),  # Punycode -> Unicode
        ("USER@BÜCHER.com", "user@bücher.com"),
        ("ÅSA@example.com", "åsa@example.com"),
    ],
)
def test_canonical_email(raw: str, expected: str) -> None:
    assert canonical_email(raw) == expected
    assert email_rate_limit_key(raw) == expected


@pytest.mark.parametrize(
    "raw",
    ["", "   ", "not-an-email", "a@b", "user@example.com.", "user@localhost", "a@example.test",
     "two@@example.com", ("x" * 250) + "@example.com"],
)
def test_invalid_email_syntax_has_no_canonical_form_but_a_stable_key(raw: str) -> None:
    assert canonical_email(raw) is None
    assert email_rate_limit_key(raw) == email_rate_limit_key(f"  {raw.upper()} ".lower()) or raw == ""


def test_punycode_and_unicode_domains_are_one_account(client: TestClient, app: FastAPI) -> None:
    assert register(client, "user@xn--bcher-kva.com").json()["user"]["email"] == "user@bücher.com"
    duplicate = register(client, "USER@bücher.com")
    assert duplicate.status_code == 409
    assert login(client, "user@bücher.com").status_code == 200
    assert login(client, " user@XN--BCHER-KVA.com ").status_code == 200
    assert user_count(app) == 1


def test_nfd_and_nfc_spellings_are_one_account(client: TestClient) -> None:
    assert register(client, "José@example.com").status_code == 201
    assert register(client, "josé@example.com").status_code == 409
    assert login(client, "JOSÉ@EXAMPLE.COM").status_code == 200


def test_invalid_registration_email_is_a_validation_error(client: TestClient) -> None:
    response = register(client, "not-an-email")
    assert response.status_code == 422
    assert {d["field"] for d in response.json()["error"]["details"]} == {"email"}


# =========================================================================== token cache headers


def test_token_responses_are_not_cacheable(client: TestClient) -> None:
    registered = register(client, "asha@example.com")
    logged_in = login(client, "asha@example.com")
    refreshed = client.post(
        f"{API}/auth/refresh", json={"refresh_token": logged_in.json()["tokens"]["refresh_token"]}
    )
    for response in (registered, logged_in, refreshed):
        assert response.status_code in (200, 201)
        assert "refresh_token" in response.json()["tokens"]
        assert response.headers["Cache-Control"] == "no-store"
        assert response.headers["Pragma"] == "no-cache"


# =========================================================================== trusted proxies


def test_application_ignores_forwarded_headers(client: TestClient) -> None:
    """No proxy middleware: X-Forwarded-For from any client is ignored."""
    for index in range(5):
        response = client.post(
            f"{API}/auth/register",
            json={"email": f"u{index}@example.com", "password": PASSWORD, "display_name": "T"},
            headers={"X-Forwarded-For": f"10.9.8.{index}", "X-Real-IP": f"10.9.7.{index}"},
        )
        assert response.status_code == 201
    spoofed = client.post(
        f"{API}/auth/register",
        json={"email": "u5@example.com", "password": PASSWORD, "display_name": "T"},
        headers={"X-Forwarded-For": "10.9.8.99"},
    )
    assert spoofed.status_code == 429


TRUSTED_PROXY = "10.0.0.1"


def _behind_proxy(app: FastAPI, peer: str) -> TestClient:
    # The same middleware Uvicorn installs for --proxy-headers --forwarded-allow-ips.
    return TestClient(ProxyHeadersMiddleware(app, trusted_hosts=TRUSTED_PROXY), client=(peer, 40000))


def _register_via(client: TestClient, email: str, forwarded_for: str) -> int:
    return client.post(
        f"{API}/auth/register",
        json={"email": email, "password": PASSWORD, "display_name": "T"},
        headers={"X-Forwarded-For": forwarded_for},
    ).status_code


def test_untrusted_peer_cannot_choose_its_rate_limit_identity(app: FastAPI) -> None:
    with _behind_proxy(app, peer="203.0.113.9") as attacker:
        statuses = [_register_via(attacker, f"a{i}@example.com", f"198.51.100.{i}") for i in range(6)]
    assert statuses == [201] * 5 + [429]


def test_trusted_proxy_forwards_real_client_addresses(app: FastAPI) -> None:
    with _behind_proxy(app, peer=TRUSTED_PROXY) as proxy:
        # Six different real clients behind the proxy: each has its own bucket.
        assert [_register_via(proxy, f"c{i}@example.com", f"198.51.100.{i}") for i in range(6)] == [201] * 6
        # One client, spoofing extra left-most entries: the right-most untrusted hop is
        # used, so all attempts land in the same bucket.
        statuses = [
            _register_via(proxy, f"s{i}@example.com", f"1.2.3.{i}, 198.51.100.200") for i in range(6)
        ]
    assert statuses == [201] * 5 + [429]
