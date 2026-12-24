"""Database-availability classification (TECHNICAL_DESIGN §C2.5): the classifier, the
global handler (503 only for genuine availability failures, 500 otherwise) and the rate
limiter's fail-closed behaviour with the same classification.

SQLite errors are produced for real; PostgreSQL errors are simulated driver exceptions
(no live PostgreSQL server is used).
"""

import logging
import shutil
import sqlite3
from collections.abc import Callable, Iterator
from contextlib import closing
from pathlib import Path
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, func, pool, select, text
from sqlalchemy import exc as sa_exc

from app.db.availability import is_database_unavailable
from app.db.models import User
from app.main import create_app
from app.services import auth as auth_service
from app.services.rate_limit import DatabaseRateLimitStore
from tests.conftest import make_settings, sqlite_url

API = "/api/v1"


# --------------------------------------------------------------------------- helpers


def _capture(action: Callable[[], Any]) -> BaseException:
    with pytest.raises(sa_exc.SQLAlchemyError) as info:
        action()
    return info.value


@pytest.fixture
def plain_db(tmp_path: Path) -> Iterator[Path]:
    """A rollback-journal SQLite file with one table (an exclusive lock blocks writers)."""
    path = tmp_path / "plain.db"
    with closing(sqlite3.connect(path)) as connection:
        connection.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT UNIQUE)")
        connection.execute("INSERT INTO t (v) VALUES ('a')")
        connection.commit()
    yield path


def _execute(url: str, sql: str, **engine_args: Any) -> Callable[[], None]:
    def run() -> None:
        engine = create_engine(url, poolclass=pool.NullPool, **engine_args)
        try:
            with engine.begin() as connection:
                connection.execute(text(sql))
        finally:
            engine.dispose()

    return run


# --------------------------------------------------------------------------- real SQLite errors


def test_locked_database_is_unavailable(plain_db: Path) -> None:
    holder = sqlite3.connect(plain_db)
    try:
        holder.execute("BEGIN EXCLUSIVE")
        exc = _capture(
            _execute(sqlite_url(plain_db), "INSERT INTO t (v) VALUES ('b')", connect_args={"timeout": 0})
        )
    finally:
        holder.rollback()
        holder.close()
    assert isinstance(exc, sa_exc.OperationalError)
    assert "locked" in str(exc.orig)
    assert is_database_unavailable(exc)


def test_unopenable_database_is_unavailable(tmp_path: Path) -> None:
    exc = _capture(_execute(sqlite_url(tmp_path / "missing-dir" / "x.db"), "SELECT 1"))
    assert isinstance(exc, sa_exc.OperationalError)
    assert is_database_unavailable(exc)


@pytest.mark.parametrize(
    "sql",
    ["SELEC 1", "SELECT * FROM no_such_table", "INSERT INTO t (no_such_column) VALUES (1)"],
)
def test_sqlite_programming_mistakes_reported_as_operational_are_not_unavailable(
    plain_db: Path, sql: str
) -> None:
    exc = _capture(_execute(sqlite_url(plain_db), sql))
    assert isinstance(exc, sa_exc.OperationalError)  # SQLite's own classification
    assert not is_database_unavailable(exc)


def test_integrity_violation_is_not_unavailable(plain_db: Path) -> None:
    exc = _capture(_execute(sqlite_url(plain_db), "INSERT INTO t (v) VALUES ('a')"))
    assert isinstance(exc, sa_exc.IntegrityError)
    assert not is_database_unavailable(exc)


def test_pool_timeout_is_unavailable(plain_db: Path) -> None:
    engine = create_engine(
        sqlite_url(plain_db), poolclass=pool.QueuePool, pool_size=1, max_overflow=0, pool_timeout=0.05
    )
    try:
        with engine.connect():
            exc = _capture(lambda: engine.connect())
    finally:
        engine.dispose()
    assert isinstance(exc, sa_exc.TimeoutError)
    assert is_database_unavailable(exc)


# --------------------------------------------------------------------------- simulated errors


def _sqlite_error(code: int) -> sa_exc.OperationalError:
    orig = sqlite3.OperationalError("simulated")
    orig.sqlite_errorcode = code  # type: ignore[attr-defined]
    return sa_exc.OperationalError("SELECT 1", {}, orig)


@pytest.mark.parametrize(
    ("code", "expected"),
    [
        (5, True),  # SQLITE_BUSY
        (5 | (3 << 8), True),  # SQLITE_BUSY_TIMEOUT
        (6, True),  # SQLITE_LOCKED
        (10, True),  # SQLITE_IOERR
        (10 | (1 << 8), True),  # SQLITE_IOERR_READ
        (10 | (3 << 8), True),  # SQLITE_IOERR_WRITE
        (13, True),  # SQLITE_FULL
        (14, True),  # SQLITE_CANTOPEN
        (1, False),  # SQLITE_ERROR (syntax, missing table)
        (8, False),  # SQLITE_READONLY
        (11, False),  # SQLITE_CORRUPT
        (19, False),  # SQLITE_CONSTRAINT
    ],
)
def test_sqlite_codes(code: int, expected: bool) -> None:
    assert is_database_unavailable(_sqlite_error(code)) is expected


class _PsycopgError(Exception):
    def __init__(self, sqlstate: str | None) -> None:
        super().__init__("simulated")
        self.sqlstate = sqlstate


class _Psycopg2Error(Exception):
    def __init__(self, pgcode: str | None) -> None:
        super().__init__("simulated")
        self.pgcode = pgcode


@pytest.mark.parametrize(
    ("state", "expected"),
    [
        ("08000", True),
        ("08001", True),
        ("08003", True),
        ("08006", True),
        ("53300", True),
        ("57P01", True),
        ("57P02", True),
        ("57P03", True),
        ("55P03", True),
        ("40001", False),  # serialization failure: retryable, not availability
        ("40P01", False),  # deadlock
        ("57014", False),  # query cancelled
        ("53100", False),  # disk full (not in the agreed list)
        ("42P01", False),  # undefined table
        ("XX000", False),
        (None, False),
        ("08", False),  # malformed
    ],
)
def test_postgresql_sqlstates(state: str | None, expected: bool) -> None:
    for orig in (_PsycopgError(state), _Psycopg2Error(state)):
        assert is_database_unavailable(sa_exc.OperationalError("SELECT 1", {}, orig)) is expected


def test_postgresql_codes_count_only_on_operational_errors() -> None:
    orig = _PsycopgError("08006")
    assert not is_database_unavailable(sa_exc.ProgrammingError("SELECT 1", {}, orig))
    assert not is_database_unavailable(sa_exc.IntegrityError("SELECT 1", {}, orig))


def test_invalidated_connection_is_unavailable() -> None:
    exc = sa_exc.DBAPIError("SELECT 1", {}, Exception("gone"), connection_invalidated=True)
    assert is_database_unavailable(exc)
    assert not is_database_unavailable(sa_exc.DBAPIError("SELECT 1", {}, Exception("x")))


def test_non_database_exceptions_are_not_unavailable() -> None:
    assert not is_database_unavailable(ValueError("x"))
    assert not is_database_unavailable(sa_exc.NoResultFound())
    assert not is_database_unavailable(sa_exc.DataError("SELECT 1", {}, Exception("x")))


# --------------------------------------------------------------------------- global handler


SECRET_SQL = "SELECT secret_column FROM sensitive_table WHERE token = 'abc'"


@pytest.mark.parametrize(
    ("raised", "status_code", "code"),
    [
        (_sqlite_error(5), 503, "SERVICE_UNAVAILABLE"),
        (sa_exc.OperationalError(SECRET_SQL, {}, _PsycopgError("57P01")), 503, "SERVICE_UNAVAILABLE"),
        (sa_exc.TimeoutError("QueuePool limit reached"), 503, "SERVICE_UNAVAILABLE"),
        (_sqlite_error(1), 500, "INTERNAL_ERROR"),
        (sa_exc.ProgrammingError(SECRET_SQL, {}, Exception("x")), 500, "INTERNAL_ERROR"),
        (sa_exc.IntegrityError(SECRET_SQL, {}, Exception("x")), 500, "INTERNAL_ERROR"),
        (sa_exc.DataError(SECRET_SQL, {}, Exception("x")), 500, "INTERNAL_ERROR"),
    ],
)
def test_global_handler_maps_only_availability_failures_to_503(
    client: TestClient,
    monkeypatch: pytest.MonkeyPatch,
    caplog: pytest.LogCaptureFixture,
    raised: Exception,
    status_code: int,
    code: str,
) -> None:
    def failing_register(*args: Any, **kwargs: Any) -> Any:
        raise raised

    monkeypatch.setattr(auth_service, "register", failing_register)
    with caplog.at_level(logging.DEBUG):
        response = client.post(
            f"{API}/auth/register",
            json={"email": "asha@example.com", "password": "correct-horse-battery", "display_name": "A"},
        )
    assert response.status_code == status_code
    error = response.json()["error"]
    assert error["code"] == code
    assert error["request_id"] == response.headers["X-Request-ID"]
    if status_code == 503:
        assert response.headers["Retry-After"] == "5"
    else:
        assert "Retry-After" not in response.headers
    assert "secret" not in response.text
    logged = " ".join(record.getMessage() for record in caplog.records)
    assert type(raised).__name__ in logged
    assert "sensitive_table" not in logged and "secret_column" not in logged
    assert not any(record.exc_info for record in caplog.records)


def test_duplicate_email_still_returns_409(client: TestClient) -> None:
    body = {"email": "asha@example.com", "password": "correct-horse-battery", "display_name": "A"}
    assert client.post(f"{API}/auth/register", json=body).status_code == 201
    response = client.post(f"{API}/auth/register", json=body)
    assert response.status_code == 409
    assert response.json()["error"]["code"] == "EMAIL_ALREADY_REGISTERED"


# --------------------------------------------------------------------------- rate limiter


@pytest.fixture
def make_app(migrated_template: Path, tmp_path: Path) -> Callable[[], FastAPI]:
    def factory() -> FastAPI:
        path = tmp_path / "rl.db"
        shutil.copyfile(migrated_template, path)
        return create_app(make_settings(sqlite_url(path)))

    return factory


def _auth_requests(client: TestClient) -> list[Any]:
    return [
        client.post(
            f"{API}/auth/register",
            json={"email": "asha@example.com", "password": "correct-horse-battery", "display_name": "A"},
        ),
        client.post(f"{API}/auth/login", json={"email": "asha@example.com", "password": "x" * 10}),
        client.post(f"{API}/auth/refresh", json={"refresh_token": "t"}),
        client.post(f"{API}/auth/logout", json={"refresh_token": "t"}),
    ]


def _users(app: FastAPI) -> int:
    with app.state.session_factory() as session:
        return int(session.scalar(select(func.count()).select_from(User)) or 0)


def test_rate_limiter_unexpected_storage_error_fails_closed_with_500(
    make_app: Callable[[], FastAPI], plain_db: Path
) -> None:
    """A store whose table is missing raises a non-availability error: still refused."""
    app = make_app()
    with TestClient(app) as client:
        broken = create_engine(sqlite_url(plain_db))  # no rate_limit_counters table
        app.state.rate_limiter._store = DatabaseRateLimitStore(broken)
        for response in _auth_requests(client):
            assert response.status_code == 500
            assert response.json()["error"]["code"] == "INTERNAL_ERROR"
            assert "Retry-After" not in response.headers
        broken.dispose()
        assert _users(app) == 0


def test_rate_limiter_locked_storage_fails_closed_with_503(
    make_app: Callable[[], FastAPI], tmp_path: Path
) -> None:
    app = make_app()
    counters_db = tmp_path / "counters.db"
    shutil.copyfile(app.state.settings.database_url.removeprefix("sqlite:///"), counters_db)
    locked = create_engine(sqlite_url(counters_db), connect_args={"timeout": 0})
    holder = sqlite3.connect(counters_db)
    with TestClient(app) as client:
        app.state.rate_limiter._store = DatabaseRateLimitStore(locked)
        holder.execute("BEGIN EXCLUSIVE")
        try:
            for response in _auth_requests(client):
                assert response.status_code == 503
                assert response.json()["error"]["code"] == "SERVICE_UNAVAILABLE"
                assert response.headers["Retry-After"] == "5"
        finally:
            holder.rollback()
            holder.close()
            locked.dispose()
        assert _users(app) == 0


def test_rate_limiter_non_database_store_failure_is_refused(
    make_app: Callable[[], FastAPI], monkeypatch: pytest.MonkeyPatch
) -> None:
    app = make_app()
    with TestClient(app, raise_server_exceptions=False) as client:

        def explode(*args: Any, **kwargs: Any) -> int:
            raise RuntimeError("store bug")

        monkeypatch.setattr(app.state.rate_limiter._store, "increment", explode)
        for response in _auth_requests(client):
            assert response.status_code == 500
        assert _users(app) == 0
