"""Engine creation, SQLite connection handling and request-scoped sessions."""

from collections.abc import Iterator
from sqlite3 import Connection as SQLiteConnection
from typing import Any

from fastapi import Request
from sqlalchemy import Engine, create_engine, event
from sqlalchemy.engine import make_url
from sqlalchemy.orm import Session, sessionmaker


def _is_in_memory_sqlite(database: str | None) -> bool:
    return database in (None, "", ":memory:") or (database or "").startswith("file::memory:")


def create_db_engine(
    database_url: str, *, echo: bool = False, sqlite_busy_timeout: float | None = None
) -> Engine:
    """Create the application engine.

    For SQLite:
    - ``check_same_thread=False`` because FastAPI runs synchronous endpoints in a
      thread pool, so a pooled connection may be used by a different thread than
      the one that opened it (each request still uses its own session);
    - ``PRAGMA foreign_keys=ON`` on every connection, since SQLite does not enforce
      foreign keys by default (TECHNICAL_DESIGN §B1);
    - WAL journal mode for file databases, for better read concurrency.

    ``sqlite_busy_timeout`` overrides how long a connection waits for SQLite's write lock
    (driver default 5 s). The application never sets it; tests use it to remove a
    wall-clock dependency under heavy contention.
    """
    url = make_url(database_url)
    connect_args: dict[str, Any] = {}
    is_sqlite = url.get_backend_name() == "sqlite"
    if is_sqlite:
        connect_args["check_same_thread"] = False
        if sqlite_busy_timeout is not None:
            connect_args["timeout"] = sqlite_busy_timeout

    # hide_parameters: bound values (password hashes, token hashes, personal data) are
    # never written to SQL logs or embedded in database exception messages.
    engine = create_engine(url, echo=echo, connect_args=connect_args, hide_parameters=True)

    if is_sqlite:
        use_wal = not _is_in_memory_sqlite(url.database)

        @event.listens_for(engine, "connect")
        def _set_sqlite_pragmas(dbapi_connection: SQLiteConnection, _record: object) -> None:
            cursor = dbapi_connection.cursor()
            try:
                cursor.execute("PRAGMA foreign_keys=ON")
                if use_wal:
                    cursor.execute("PRAGMA journal_mode=WAL")
            finally:
                cursor.close()

    return engine


def create_session_factory(engine: Engine) -> sessionmaker[Session]:
    """Create the session factory bound to ``engine``."""
    return sessionmaker(bind=engine, autoflush=False, expire_on_commit=False)


def get_db(request: Request) -> Iterator[Session]:
    """FastAPI dependency yielding one session per request.

    The session is rolled back if the request handler raises, and always closed.
    Handlers commit explicitly when they write.
    """
    session_factory: sessionmaker[Session] = request.app.state.session_factory
    session = session_factory()
    try:
        yield session
    except Exception:
        session.rollback()
        raise
    finally:
        session.close()
