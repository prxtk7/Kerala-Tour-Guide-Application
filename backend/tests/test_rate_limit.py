"""Database-backed rate limiting (TECHNICAL_DESIGN §C2.6): every approved limit, counter
semantics, atomicity under concurrency, expiry, cleanup and fail-closed behaviour.

All accounts, addresses and tokens are synthetic test values.
"""

import shutil
import threading
import time
from collections.abc import Callable, Iterator
from contextlib import contextmanager
from pathlib import Path
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, case, create_engine, func, select
from sqlalchemy.dialects import postgresql

from app.core.config import RateLimit
from app.core.errors import ApiError
from app.db.models import RateLimitCounter, User
from app.db.session import create_db_engine, create_session_factory
from app.main import create_app
from app.services import auth as auth_service
from app.services import auth_guard
from app.services.rate_limit import (
    DatabaseRateLimitStore,
    Policy,
    RateLimiter,
    RateLimited,
    Rule,
)
from tests.conftest import TEST_RATE_LIMIT_KEY, make_settings, sqlite_url

API = "/api/v1"
PASSWORD = "correct-horse-battery"
WRONG = "wrong-password-123"


@pytest.fixture
def make_app(migrated_template: Path, tmp_path: Path) -> Callable[..., FastAPI]:
    counter = iter(range(1000))

    def factory(**overrides: Any) -> FastAPI:
        path = tmp_path / f"rl-{next(counter)}.db"
        shutil.copyfile(migrated_template, path)
        return create_app(make_settings(sqlite_url(path), **overrides))

    return factory


@contextmanager
def running(app: FastAPI, ip: str = "198.51.100.1") -> Iterator[TestClient]:
    """Run the lifespan once; extra clients for other IPs use ``from_ip``."""
    with TestClient(app, client=(ip, 50000)) as client:
        yield client


def from_ip(app: FastAPI, ip: str) -> TestClient:
    return TestClient(app, client=(ip, 50000))  # lifespan already running


def register(client: TestClient, email: str, password: str = PASSWORD) -> Any:
    return client.post(
        f"{API}/auth/register", json={"email": email, "password": password, "display_name": "T"}
    )


def login(client: TestClient, email: str, password: str = PASSWORD) -> Any:
    return client.post(f"{API}/auth/login", json={"email": email, "password": password})


def code(response: Any) -> str:
    return response.json()["error"]["code"]


def assert_rate_limited(response: Any) -> int:
    assert response.status_code == 429, response.text
    error = response.json()["error"]
    assert error["code"] == "RATE_LIMITED"
    assert error["message"] == "Too many requests. Try again later."
    assert "details" not in error
    retry_after = int(response.headers["Retry-After"])
    assert retry_after >= 1
    return retry_after


def contention_engine(database_url: str) -> Engine:
    """Application engine with a 60-second SQLite busy timeout (default 5 s).

    Under heavy CPU contention a writer can wait more than 5 s for SQLite's write lock;
    the store then correctly fails closed (``RateLimitUnavailable``), but the concurrency
    tests below assert counting, not overload behaviour (covered by the fail-closed
    tests). The longer lock wait removes that wall-clock dependency.
    """
    return create_db_engine(database_url, sqlite_busy_timeout=60)


def pinned_clock() -> Callable[[], float]:
    """A clock fixed 30 s into the current UTC day.

    Every approved window length (60, 900, 3600 and 86400 s) divides 86400, so this
    instant is inside exactly one window of every rule. Concurrency tests use it so a
    burst can never straddle a window boundary: fixed windows deliberately allow up to
    2 x limit across a boundary (TECHNICAL_DESIGN §C2.6 "Known limitation"), which made
    exact-count assertions depend on the wall clock.
    """
    instant = float(int(time.time()) // 86400 * 86400 + 30)
    return lambda: instant


def counters(app: FastAPI) -> list[RateLimitCounter]:
    with app.state.session_factory() as session:
        return list(session.scalars(select(RateLimitCounter)))


# =========================================================================== approved limits


def test_default_policy_matches_the_approved_limits(make_app: Callable[..., FastAPI]) -> None:
    policy = Policy.from_settings(make_app().state.settings)
    assert {name: getattr(policy, name).limit for name in Policy.__dataclass_fields__} == {
        "login_ip_short": RateLimit(30, 900),
        "login_ip_daily": RateLimit(200, 86400),
        "login_account_failures_short": RateLimit(10, 900),
        "login_account_failures_daily": RateLimit(50, 86400),
        "login_ip_account_failures": RateLimit(5, 60),
        "register_ip_hourly": RateLimit(5, 3600),
        "register_ip_daily": RateLimit(20, 86400),
        "refresh_token": RateLimit(6, 60),
        "refresh_ip": RateLimit(300, 3600),
        "logout_ip": RateLimit(60, 3600),
        # Phase 7 (TECHNICAL_DESIGN §C2.6): itinerary endpoints, per user.
        "itinerary_generate_user": RateLimit(10, 3600),
        "itinerary_schedule_user": RateLimit(60, 3600),
    }


def test_register_per_ip_hourly_limit(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app) as client:
        for index in range(5):
            assert register(client, f"user{index}@example.com").status_code == 201
        retry_after = assert_rate_limited(register(client, "user5@example.com"))
        assert retry_after <= 3600
        assert register(from_ip(app, "198.51.100.2"), "user6@example.com").status_code == 201
        with app.state.session_factory() as session:
            assert session.scalar(select(func.count()).select_from(User)) == 6


def test_register_per_ip_daily_limit(make_app: Callable[..., FastAPI]) -> None:
    app = make_app(rate_limit_register_ip_hourly="100/3600", rate_limit_register_ip_daily="3/86400")
    with running(app) as client:
        for index in range(3):
            assert register(client, f"user{index}@example.com").status_code == 201
        assert assert_rate_limited(register(client, "user3@example.com")) <= 86400


def test_register_attempts_with_invalid_bodies_still_count(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app) as client:
        for _ in range(5):
            assert register(client, "not-an-email").status_code == 422
        assert_rate_limited(register(client, "valid@example.com"))


def test_login_per_ip_short_limit_counts_every_attempt(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app) as client:
        for index in range(30):  # different accounts: only the per-IP limit applies
            assert login(client, f"nobody{index}@example.com").status_code == 401
        assert_rate_limited(login(client, "nobody30@example.com"))
        assert login(from_ip(app, "198.51.100.9"), "nobody31@example.com").status_code == 401


def test_login_per_ip_daily_limit(make_app: Callable[..., FastAPI]) -> None:
    app = make_app(rate_limit_login_ip_short="100/900", rate_limit_login_ip_daily="3/86400")
    with running(app) as client:
        for index in range(3):
            assert login(client, f"nobody{index}@example.com").status_code == 401
        assert_rate_limited(login(client, "nobody3@example.com"))


def test_login_per_ip_and_account_failures_block_before_argon2(
    make_app: Callable[..., FastAPI], monkeypatch: pytest.MonkeyPatch
) -> None:
    app = make_app()
    verifications: list[str] = []
    real_verify = auth_service.verify_password
    monkeypatch.setattr(
        auth_service,
        "verify_password",
        lambda stored, pw: (verifications.append(pw), real_verify(stored, pw))[1],
    )
    with running(app) as client:
        assert register(client, "asha@example.com").status_code == 201
        for _ in range(5):
            assert code(login(client, "asha@example.com", WRONG)) == "INVALID_CREDENTIALS"
        # Even the correct password is refused without running Argon2.
        assert_rate_limited(login(client, "asha@example.com", PASSWORD))
    assert verifications == [WRONG] * 5


def test_login_per_account_failures_short_limit_across_ips(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app):
        assert register(from_ip(app, "192.0.2.250"), "asha@example.com").status_code == 201
        for index in range(10):  # rotating IPs cannot bypass the account limit
            response = login(from_ip(app, f"192.0.2.{index}"), "asha@example.com", WRONG)
            assert code(response) == "INVALID_CREDENTIALS"
        assert_rate_limited(login(from_ip(app, "192.0.2.99"), "asha@example.com", PASSWORD))


def test_login_per_account_failures_daily_limit(make_app: Callable[..., FastAPI]) -> None:
    app = make_app(
        rate_limit_login_account_failures_short="1000/900",
        rate_limit_login_account_failures_daily="3/86400",
    )
    with running(app):
        for index in range(3):
            response = login(from_ip(app, f"192.0.2.{index}"), "asha@example.com", WRONG)
            assert code(response) == "INVALID_CREDENTIALS"
        assert_rate_limited(login(from_ip(app, "192.0.2.50"), "asha@example.com", WRONG))


def test_refresh_per_token_limit(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app) as client:
        for _ in range(6):
            response = client.post(f"{API}/auth/refresh", json={"refresh_token": "same-token"})
            assert code(response) == "REFRESH_TOKEN_INVALID"
        assert_rate_limited(client.post(f"{API}/auth/refresh", json={"refresh_token": "same-token"}))
        other = client.post(f"{API}/auth/refresh", json={"refresh_token": "another-token"})
        assert code(other) == "REFRESH_TOKEN_INVALID"


def test_refresh_per_ip_limit(make_app: Callable[..., FastAPI]) -> None:
    app = make_app(rate_limit_refresh_ip="3/3600")
    with running(app) as client:
        for index in range(3):
            response = client.post(f"{API}/auth/refresh", json={"refresh_token": f"t{index}"})
            assert code(response) == "REFRESH_TOKEN_INVALID"
        assert_rate_limited(client.post(f"{API}/auth/refresh", json={"refresh_token": "t3"}))


def test_logout_per_ip_limit(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app) as client:
        for index in range(60):
            assert client.post(f"{API}/auth/logout", json={"refresh_token": f"t{index}"}).status_code == 204
        assert_rate_limited(client.post(f"{API}/auth/logout", json={"refresh_token": "t60"}))


# =========================================================================== counter semantics


def test_unknown_and_known_accounts_are_limited_identically(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app) as client:
        assert register(client, "asha@example.com").status_code == 201
        outcomes = {}
        for email, ip in (("asha@example.com", "203.0.113.1"), ("ghost@example.com", "203.0.113.2")):
            responses = [login(from_ip(app, ip), email, WRONG) for _ in range(6)]
            outcomes[email] = [(r.status_code, code(r)) for r in responses]
        assert outcomes["asha@example.com"] == outcomes["ghost@example.com"]
        assert outcomes["ghost@example.com"][-1] == (429, "RATE_LIMITED")


def test_invalid_login_email_is_invalid_credentials_and_still_limited(
    make_app: Callable[..., FastAPI],
) -> None:
    app = make_app()
    with running(app) as client:
        unknown = login(client, "ghost@example.com", WRONG)
        invalid = login(client, "not an email at all", WRONG)
        strip = lambda r: {k: v for k, v in r.json()["error"].items() if k != "request_id"}  # noqa: E731
        assert invalid.status_code == unknown.status_code == 401
        assert strip(invalid) == strip(unknown)
        for _ in range(4):
            assert code(login(client, "not an email at all", WRONG)) == "INVALID_CREDENTIALS"
        assert_rate_limited(login(client, "not an email at all", WRONG))


def test_equivalent_email_spellings_share_one_account_counter(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app) as client:
        spellings = ["user@bücher.com", "USER@xn--bcher-kva.com", "  user@BÜCHER.com "]
        for index in range(5):
            assert code(login(client, spellings[index % 3], WRONG)) == "INVALID_CREDENTIALS"
        assert_rate_limited(login(client, spellings[0], WRONG))


def test_failed_attempts_are_persisted_as_hmacs_only(
    make_app: Callable[..., FastAPI], tmp_path: Path
) -> None:
    app = make_app()
    with running(app, ip="203.0.113.77") as client:
        login(client, "secret.person@example.com", WRONG)
        rows = counters(app)
        database = Path(app.state.settings.database_url.removeprefix("sqlite:///"))
        content = b"".join(
            path.read_bytes() for path in (database, Path(f"{database}-wal")) if path.exists()
        )
    assert {row.scope for row in rows} == {
        "login_ip_short",
        "login_ip_daily",
        "login_ip_account_fail",
        "login_account_fail_short",
        "login_account_fail_daily",
    }
    assert all(len(row.subject_hmac) == 64 and row.count == 1 for row in rows)
    for raw in (b"secret.person@example.com", b"203.0.113.77"):
        assert raw not in content


def test_successful_login_resets_failure_counters(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app) as client:
        assert register(client, "asha@example.com").status_code == 201
        for _ in range(4):
            login(client, "asha@example.com", WRONG)
        assert login(client, "asha@example.com", PASSWORD).status_code == 200
        failure_scopes = {"login_ip_account_fail", "login_account_fail_short", "login_account_fail_daily"}
        assert not [row for row in counters(app) if row.scope in failure_scopes]
        for _ in range(5):  # a full fresh allowance after the reset
            assert code(login(client, "asha@example.com", WRONG)) == "INVALID_CREDENTIALS"
        assert_rate_limited(login(client, "asha@example.com", WRONG))


def test_rate_limit_responses_do_not_reveal_the_scope(make_app: Callable[..., FastAPI]) -> None:
    app = make_app(rate_limit_register_ip_hourly="1/3600", rate_limit_logout_ip="1/3600")
    with running(app) as client:
        register(client, "a@example.com")
        first = register(client, "b@example.com")
        client.post(f"{API}/auth/logout", json={"refresh_token": "x"})
        second = client.post(f"{API}/auth/logout", json={"refresh_token": "y"})
        bodies = [{k: v for k, v in r.json()["error"].items() if k != "request_id"} for r in (first, second)]
        assert bodies[0] == bodies[1]
        for response in (first, second):
            assert "register" not in response.text and "logout" not in response.text


# =========================================================================== windows, expiry, cleanup


class FakeClock:
    def __init__(self, now: float) -> None:
        self.now = now

    def __call__(self) -> float:
        return self.now


def test_retry_after_is_the_time_left_in_the_window_and_counters_expire(
    make_app: Callable[..., FastAPI],
) -> None:
    app = make_app(rate_limit_logout_ip="2/60")
    with running(app) as client:
        clock = FakeClock(1_000_000_123.4)  # window [1_000_000_080, 1_000_000_140)
        app.state.rate_limiter.clock = clock
        for _ in range(2):
            assert client.post(f"{API}/auth/logout", json={"refresh_token": "x"}).status_code == 204
        response = client.post(f"{API}/auth/logout", json={"refresh_token": "x"})
        assert assert_rate_limited(response) == 17  # ceil(1_000_000_140 - 1_000_000_123.4)
        clock.now = 1_000_000_140  # next window
        assert client.post(f"{API}/auth/logout", json={"refresh_token": "x"}).status_code == 204


def test_cleanup_removes_only_expired_windows(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app):
        store = DatabaseRateLimitStore(app.state.engine)
        store.increment("s", "a" * 64, 100, 160, cap=10)
        store.increment("s", "b" * 64, 100, 200, cap=10)
        store.increment("s", "c" * 64, 200, 260, cap=10)
        assert store.cleanup(now=200) == 2
        assert [(row.subject_hmac[0], row.window_end) for row in counters(app)] == [("c", 260)]
        assert store.cleanup(now=200) == 0


def test_cleanup_command(make_app: Callable[..., FastAPI], monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]) -> None:
    from app.cli import cleanup_rate_limits

    app = make_app()
    with running(app):
        DatabaseRateLimitStore(app.state.engine).increment("s", "a" * 64, 1, 2, cap=10)  # expired
        monkeypatch.setenv("DATABASE_URL", app.state.settings.database_url)
        assert cleanup_rate_limits.main() == 0  # needs no application secrets
        assert "Deleted 1 expired" in capsys.readouterr().out
        assert counters(app) == []


# =========================================================================== concurrency


@pytest.mark.parametrize("attempt", range(5))
@pytest.mark.parametrize("workers", [10, 25])
def test_concurrent_hits_never_exceed_the_limit(
    make_app: Callable[..., FastAPI], attempt: int, workers: int
) -> None:
    app = make_app()
    engine = contention_engine(app.state.settings.database_url)
    try:
        limiter = RateLimiter(
            DatabaseRateLimitStore(engine), TEST_RATE_LIMIT_KEY.encode(), clock=pinned_clock()
        )
        rule = Rule("concurrency_test", RateLimit(5, 3600))
        barrier = threading.Barrier(workers)
        results: list[bool] = []
        lock = threading.Lock()

        def hit() -> None:
            barrier.wait()
            try:
                limiter.hit(rule, "ip", "203.0.113.5")
                allowed = True
            except RateLimited:
                allowed = False
            with lock:
                results.append(allowed)

        threads = [threading.Thread(target=hit) for _ in range(workers)]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join(timeout=30)

        assert results.count(True) == 5
        assert results.count(False) == workers - 5
        with create_session_factory(engine)() as session:
            # Saturated at limit + 1, however many requests arrived.
            assert session.scalars(select(RateLimitCounter.count)).one() == 6
    finally:
        engine.dispose()


def _concurrent_failed_logins(
    app: FastAPI, monkeypatch: pytest.MonkeyPatch, workers: int = 12
) -> tuple[list[str], int, dict[str, int]]:
    """``workers`` simultaneous wrong-password logins for one account from one IP.

    Returns the outcome codes, how many attempts reached Argon2 verification, and the
    failure counters (scope -> count) left in the database.
    """
    settings = app.state.settings
    engine = contention_engine(settings.database_url)
    factory = create_session_factory(engine)
    verifications: list[int] = []
    real_verify = auth_service.verify_password
    monkeypatch.setattr(
        auth_service,
        "verify_password",
        lambda stored, pw: (verifications.append(1), real_verify(stored, pw))[1],
    )
    try:
        with factory() as session:
            auth_service.register(
                session, settings, email="asha@example.com", password=PASSWORD, display_name="A"
            )
        limiter = RateLimiter(
            DatabaseRateLimitStore(engine), TEST_RATE_LIMIT_KEY.encode(), clock=pinned_clock()
        )
        policy = Policy.from_settings(settings)
        barrier = threading.Barrier(workers)
        outcomes: list[str] = []
        lock = threading.Lock()

        def attempt_login() -> None:
            with factory() as session:
                barrier.wait()
                try:
                    auth_guard.login(
                        limiter, policy, session, settings,
                        ip="203.0.113.5", raw_email="asha@example.com", password=WRONG,
                    )
                    result = "ok"
                except ApiError as exc:
                    result = exc.code
                with lock:
                    outcomes.append(result)

        threads = [threading.Thread(target=attempt_login) for _ in range(workers)]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join(timeout=120)
        assert not any(thread.is_alive() for thread in threads)
        with factory() as session:
            failure_counters = {
                row.scope: row.count
                for row in session.scalars(select(RateLimitCounter))
                if row.scope in FAILURE_SCOPES
            }
        return outcomes, len(verifications), failure_counters
    finally:
        engine.dispose()


@pytest.mark.parametrize("attempt", range(3))
@pytest.mark.parametrize("hash_concurrency", [4, 12])
def test_concurrent_failed_logins_reach_argon2_at_most_limit_times(
    make_app: Callable[..., FastAPI],
    monkeypatch: pytest.MonkeyPatch,
    attempt: int,
    hash_concurrency: int,
) -> None:
    """Rate-limit atomicity under concurrency: within one window, exactly the limit (5)
    of 12 simultaneous wrong-password attempts reaches Argon2.

    Two wall-clock dependencies made the exact assertion intermittently wrong, neither a
    product defect:
    - the burst could straddle the 60-second IP+account window, where fixed windows
      deliberately admit up to 2 x limit (reproduced: 6+ INVALID_CREDENTIALS) — the
      limiter's clock is now pinned inside one window (``pinned_clock``);
    - with the default 2-second Argon2 capacity wait, CPU contention made some threads
      give up (``SERVICE_BUSY``, correct behaviour) — the wait is now 30 s, tested at the
      production default of 4 slots (attempts queue) and with 12 (all at once).
    Capacity exhaustion and window boundaries have their own tests below.
    """
    app = make_app(password_hash_concurrency=hash_concurrency, password_hash_wait_seconds=30)
    outcomes, verifications, failure_counters = _concurrent_failed_logins(app, monkeypatch)
    assert sorted(outcomes) == ["INVALID_CREDENTIALS"] * 5 + ["RATE_LIMITED"] * 7
    assert verifications == 5
    # IP+account consumed by all 12 (saturated at limit + 1); the account scopes only by
    # the 5 attempts that passed the IP+account limit.
    assert failure_counters == {
        "login_ip_account_fail": 6,
        "login_account_fail_short": 5,
        "login_account_fail_daily": 5,
    }


def test_failed_login_burst_across_a_window_boundary_is_limited_per_window(
    make_app: Callable[..., FastAPI], monkeypatch: pytest.MonkeyPatch
) -> None:
    """Deterministic reproduction of the intermittent failure's mechanism: the same 12
    attempts, 3 counted before a 60-second window boundary and 9 after it. Each window
    admits at most 5, so 8 reach Argon2 in total — within the documented 2 x limit
    bound, and capped overall by the 10-per-15-minutes account limit."""
    app = make_app(password_hash_wait_seconds=30)
    settings = app.state.settings
    engine = create_db_engine(settings.database_url)
    factory = create_session_factory(engine)
    verifications: list[int] = []
    real_verify = auth_service.verify_password
    monkeypatch.setattr(
        auth_service,
        "verify_password",
        lambda stored, pw: (verifications.append(1), real_verify(stored, pw))[1],
    )
    day = int(time.time()) // 86400 * 86400
    calls = {"n": 0}

    def clock() -> float:
        # Each failed attempt reads the clock once per rule it is checked against;
        # switch to the next 60-second window after the third attempt's checks.
        calls["n"] += 1
        return float(day + 59 if calls["n"] <= 9 else day + 61)

    try:
        with factory() as session:
            auth_service.register(
                session, settings, email="asha@example.com", password=PASSWORD, display_name="A"
            )
        limiter = RateLimiter(DatabaseRateLimitStore(engine), TEST_RATE_LIMIT_KEY.encode(), clock)
        policy = Policy.from_settings(settings)
        outcomes = []
        for _ in range(12):
            with factory() as session:
                try:
                    auth_guard.login(
                        limiter, policy, session, settings,
                        ip="203.0.113.5", raw_email="asha@example.com", password=WRONG,
                    )
                except ApiError as exc:
                    outcomes.append(exc.code)
        assert outcomes == ["INVALID_CREDENTIALS"] * 8 + ["RATE_LIMITED"] * 4
        assert len(verifications) == 8
        with factory() as session:
            ip_account = sorted(
                (row.window_start, row.count)
                for row in session.scalars(select(RateLimitCounter))
                if row.scope == "login_ip_account_fail"
            )
        assert ip_account == [(day, 3), (day + 60, 6)]  # 5 admitted + saturation in window 2
    finally:
        engine.dispose()


@pytest.mark.parametrize("attempt", range(5))
def test_concurrent_failed_logins_under_hashing_exhaustion_keep_the_guarantee(
    make_app: Callable[..., FastAPI], monkeypatch: pytest.MonkeyPatch, attempt: int
) -> None:
    """One Argon2 slot and no wait: how many attempts get ``SERVICE_BUSY`` depends on
    scheduling, but the guarantee must hold for every interleaving: busy attempts touch
    no counter and verify nothing, and of the ``n`` attempts that obtained capacity
    exactly ``min(5, n)`` reach Argon2 and the rest are rate limited."""
    app = make_app(password_hash_concurrency=1, password_hash_wait_seconds=0)
    outcomes, verifications, failure_counters = _concurrent_failed_logins(app, monkeypatch)
    assert len(outcomes) == 12
    assert set(outcomes) <= {"INVALID_CREDENTIALS", "RATE_LIMITED", "SERVICE_BUSY"}
    admitted = 12 - outcomes.count("SERVICE_BUSY")
    assert admitted >= 1  # the slot is free when the first attempt arrives
    assert outcomes.count("INVALID_CREDENTIALS") == min(5, admitted) == verifications
    assert outcomes.count("RATE_LIMITED") == admitted - min(5, admitted)
    assert failure_counters["login_ip_account_fail"] == min(admitted, 6)
    assert failure_counters["login_account_fail_short"] == min(admitted, 5)
    assert failure_counters["login_account_fail_daily"] == min(admitted, 5)


# =========================================================================== fail closed


def test_unavailable_counter_storage_fails_closed(
    make_app: Callable[..., FastAPI], tmp_path: Path
) -> None:
    app = make_app()
    with running(app) as client:
        broken = create_engine(sqlite_url(tmp_path / "missing-dir" / "x.db"))
        app.state.rate_limiter._store = DatabaseRateLimitStore(broken)
        for response in (
            register(client, "asha@example.com"),
            login(client, "asha@example.com"),
            client.post(f"{API}/auth/refresh", json={"refresh_token": "t"}),
            client.post(f"{API}/auth/logout", json={"refresh_token": "t"}),
        ):
            assert response.status_code == 503
            assert code(response) == "SERVICE_UNAVAILABLE"
            assert "Retry-After" in response.headers
        broken.dispose()
        assert client.get(f"{API}/health").status_code == 200
        with app.state.session_factory() as session:
            assert session.scalar(select(func.count()).select_from(User)) == 0


# =========================================================================== SQL portability


def test_counter_upsert_renders_for_postgresql() -> None:
    from sqlalchemy.dialects.postgresql import insert

    table = RateLimitCounter.__table__
    current = table.c["count"]
    statement = (
        insert(table)
        .values(scope="s", subject_hmac="h", window_start=1, window_end=2, count=1)
        .on_conflict_do_update(
            index_elements=["scope", "subject_hmac", "window_start"],
            set_={"count": case((current >= 6, current), else_=current + 1)},
        )
        .returning(current)
    )
    sql = " ".join(str(statement.compile(dialect=postgresql.dialect())).split())
    assert "ON CONFLICT (scope, subject_hmac, window_start) DO UPDATE" in sql
    assert "SET count = CASE WHEN (rate_limit_counters.count >= " in sql
    assert "THEN rate_limit_counters.count ELSE rate_limit_counters.count + " in sql
    assert "RETURNING rate_limit_counters.count" in sql


# =========================================================================== saturation


def test_exceeded_counter_saturates_at_limit_plus_one(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app):
        limiter = app.state.rate_limiter
        rule = Rule("saturation_test", RateLimit(3, 3600))
        outcomes = []
        for _ in range(50):
            try:
                limiter.hit(rule, "ip", "203.0.113.8")
                outcomes.append(True)
            except RateLimited:
                outcomes.append(False)
        assert outcomes == [True] * 3 + [False] * 47
        (row,) = counters(app)
        assert row.count == 4


def test_store_increment_never_exceeds_cap(make_app: Callable[..., FastAPI]) -> None:
    app = make_app()
    with running(app):
        store = DatabaseRateLimitStore(app.state.engine)
        returned = [store.increment("s", "d" * 64, 0, 60, cap=2) for _ in range(5)]
        assert returned == [1, 2, 2, 2, 2]


@pytest.mark.parametrize("attempt", range(5))
def test_concurrent_saturation_stays_bounded(make_app: Callable[..., FastAPI], attempt: int) -> None:
    """40 parallel requests on an already-exceeded counter: all rejected, value stays N+1."""
    app = make_app()
    engine = contention_engine(app.state.settings.database_url)
    try:
        limiter = RateLimiter(
            DatabaseRateLimitStore(engine), TEST_RATE_LIMIT_KEY.encode(), clock=pinned_clock()
        )
        rule = Rule("saturation_concurrency", RateLimit(2, 3600))
        for _ in range(3):  # 2 allowed, the third saturates the counter at 3
            try:
                limiter.hit(rule, "ip", "203.0.113.6")
            except RateLimited:
                pass
        workers = 40
        barrier = threading.Barrier(workers)
        allowed: list[bool] = []
        lock = threading.Lock()

        def hit() -> None:
            barrier.wait()
            try:
                limiter.hit(rule, "ip", "203.0.113.6")
                result = True
            except RateLimited:
                result = False
            with lock:
                allowed.append(result)

        threads = [threading.Thread(target=hit) for _ in range(workers)]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join(timeout=30)
        assert allowed == [False] * workers
        with create_session_factory(engine)() as session:
            assert session.scalars(select(RateLimitCounter.count)).one() == 3
    finally:
        engine.dispose()


# =========================================================================== login sequencing


FAILURE_SCOPES = {"login_ip_account_fail", "login_account_fail_short", "login_account_fail_daily"}


def test_service_busy_is_not_counted_as_a_failed_login(
    make_app: Callable[..., FastAPI], monkeypatch: pytest.MonkeyPatch
) -> None:
    from app.core import security

    app = make_app(password_hash_concurrency=1, password_hash_wait_seconds=0.05)
    verifications: list[str] = []
    real_verify = auth_service.verify_password
    monkeypatch.setattr(
        auth_service,
        "verify_password",
        lambda stored, pw: (verifications.append(pw), real_verify(stored, pw))[1],
    )
    with running(app) as client:
        assert register(client, "asha@example.com").status_code == 201
        slots = security._hash_slots
        assert slots.acquire(timeout=1)  # all hashing capacity is in use
        try:
            busy = [login(client, "asha@example.com", WRONG) for _ in range(8)]
        finally:
            slots.release()
        assert {(r.status_code, code(r)) for r in busy} == {(503, "SERVICE_BUSY")}
        assert verifications == []  # no password was verified while busy
        assert not [row for row in counters(app) if row.scope in FAILURE_SCOPES]
        # The whole failure allowance is still available afterwards.
        for _ in range(5):
            assert code(login(client, "asha@example.com", WRONG)) == "INVALID_CREDENTIALS"
        assert_rate_limited(login(client, "asha@example.com", WRONG))
        assert verifications == [WRONG] * 5


def test_failed_counter_clearing_creates_no_session(
    make_app: Callable[..., FastAPI], monkeypatch: pytest.MonkeyPatch
) -> None:
    from argon2 import PasswordHasher
    from sqlalchemy import update

    from app.db.models import RefreshToken
    from app.services.rate_limit import RateLimitUnavailable

    app = make_app()
    with running(app) as client:
        assert register(client, "asha@example.com").status_code == 201
        assert code(login(client, "asha@example.com", WRONG)) == "INVALID_CREDENTIALS"
        weak = PasswordHasher(time_cost=1, memory_cost=512, parallelism=1).hash(PASSWORD)
        with app.state.session_factory() as session:
            session.execute(update(User).values(password_hash=weak))  # would be upgraded on login
            session.commit()
            tokens_before = session.scalar(select(func.count()).select_from(RefreshToken))

        def failing_reset(scope: str, subject: str) -> None:
            raise RateLimitUnavailable()

        monkeypatch.setattr(app.state.rate_limiter._store, "reset", failing_reset)
        response = login(client, "asha@example.com", PASSWORD)  # correct credentials
        assert response.status_code == 503
        assert code(response) == "SERVICE_UNAVAILABLE"
        assert "access_token" not in response.text

        with app.state.session_factory() as session:
            assert session.scalar(select(func.count()).select_from(RefreshToken)) == tokens_before
            assert session.scalars(select(User.password_hash)).one() == weak  # nothing written
        # The failed attempt's counters are intact (clearing never happened).
        assert {row.scope for row in counters(app)} >= FAILURE_SCOPES
        monkeypatch.undo()
        assert login(client, "asha@example.com", PASSWORD).status_code == 200


def test_login_works_with_a_single_hashing_slot(make_app: Callable[..., FastAPI]) -> None:
    """The guard holds the slot across verify and rehash; nesting must not deadlock."""
    from argon2 import PasswordHasher
    from sqlalchemy import update

    app = make_app(password_hash_concurrency=1, password_hash_wait_seconds=0.5)
    with running(app) as client:
        assert register(client, "asha@example.com").status_code == 201
        weak = PasswordHasher(time_cost=1, memory_cost=512, parallelism=1).hash(PASSWORD)
        with app.state.session_factory() as session:
            session.execute(update(User).values(password_hash=weak))
            session.commit()
        assert code(login(client, "asha@example.com", WRONG)) == "INVALID_CREDENTIALS"
        assert code(login(client, "ghost@example.com", WRONG)) == "INVALID_CREDENTIALS"
        assert login(client, "asha@example.com", PASSWORD).status_code == 200  # verify + rehash
        with app.state.session_factory() as session:
            assert session.scalars(select(User.password_hash)).one() != weak
