"""SQLite engine configuration and session lifecycle."""

from pathlib import Path

from fastapi import Depends, FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import text
from sqlalchemy.orm import Session

from app.db.base import Base
from app.db.session import create_db_engine, create_session_factory, get_db


def test_sqlite_file_engine_enables_foreign_keys_and_wal(tmp_path: Path) -> None:
    engine = create_db_engine(f"sqlite:///{(tmp_path / 'fk.db').as_posix()}")
    try:
        with engine.connect() as connection:
            assert connection.execute(text("PRAGMA foreign_keys")).scalar_one() == 1
            assert connection.execute(text("PRAGMA journal_mode")).scalar_one() == "wal"
    finally:
        engine.dispose()


def test_in_memory_engine_enables_foreign_keys_without_wal() -> None:
    engine = create_db_engine("sqlite:///:memory:")
    try:
        with engine.connect() as connection:
            assert connection.execute(text("PRAGMA foreign_keys")).scalar_one() == 1
            assert connection.execute(text("PRAGMA journal_mode")).scalar_one() == "memory"
    finally:
        engine.dispose()


def test_session_factory_runs_queries(tmp_path: Path) -> None:
    engine = create_db_engine(f"sqlite:///{(tmp_path / 's.db').as_posix()}")
    try:
        with create_session_factory(engine)() as session:
            assert session.execute(text("SELECT 1")).scalar_one() == 1
    finally:
        engine.dispose()


def test_base_metadata_contains_the_ten_mvp_tables_and_rate_limit_counters() -> None:
    import app.db.models  # noqa: F401  (registers all models)

    assert set(Base.metadata.tables) == {
        "users",
        "refresh_tokens",
        "user_preferred_categories",
        "categories",
        "destinations",
        "destination_categories",
        "destination_opening_hours",
        "itineraries",
        "itinerary_days",
        "itinerary_stops",
        "rate_limit_counters",
        "destination_known_closures",
    }


def test_get_db_dependency_yields_and_closes_session(app: FastAPI) -> None:
    seen: list[Session] = []

    @app.get("/_test/db")
    def probe(db: Session = Depends(get_db)) -> dict[str, int]:
        seen.append(db)
        return {"value": db.execute(text("SELECT 1")).scalar_one()}

    with TestClient(app) as client:
        response = client.get("/_test/db")

    assert response.status_code == 200
    assert response.json() == {"value": 1}
    assert len(seen) == 1
    assert not seen[0].in_transaction()  # closed after the request
