"""Application start-up, health endpoint (TECHNICAL_DESIGN §C3) and API prefix."""

from pathlib import Path

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy.exc import OperationalError
from sqlalchemy.pool import Pool

from app import __version__
from app.core.config import Settings
from app.main import create_app
from tests.conftest import make_settings

HEALTHY = {"status": "ok", "database": "ok", "version": __version__}
UNAVAILABLE = {"status": "unavailable", "database": "unavailable", "version": __version__}


def _settings(tmp_path: Path, **overrides: object) -> Settings:
    overrides.setdefault("database_url", f"sqlite:///{(tmp_path / 'h.db').as_posix()}")
    return make_settings(**overrides)  # type: ignore[arg-type]


def test_application_starts_and_stops(app: FastAPI) -> None:
    with TestClient(app):
        assert app.state.engine is not None
        assert app.state.session_factory is not None
    # Lifespan shutdown completed without raising.


def test_health_returns_200_with_contract_body(client: TestClient) -> None:
    response = client.get("/api/v1/health")
    assert response.status_code == 200
    assert response.headers["content-type"].startswith("application/json")
    assert response.json() == HEALTHY
    assert response.json()["version"] == "0.1.0"


def test_health_returns_503_when_database_file_cannot_be_opened(tmp_path: Path) -> None:
    # SQLite cannot create a database inside a directory that does not exist.
    missing = (tmp_path / "missing-dir" / "db.sqlite").as_posix()
    app = create_app(_settings(tmp_path, database_url=f"sqlite:///{missing}"))
    with TestClient(app) as client:  # start-up must survive an unavailable database
        response = client.get("/api/v1/health")
    assert response.status_code == 503
    assert response.json() == UNAVAILABLE


def test_health_returns_503_when_connection_fails(
    client: TestClient, app: FastAPI, monkeypatch: pytest.MonkeyPatch
) -> None:
    def refuse(*_args: object, **_kwargs: object) -> None:
        raise OperationalError("SELECT 1", {}, Exception("database is down"))

    monkeypatch.setattr(app.state.engine, "connect", refuse)
    response = client.get("/api/v1/health")
    assert response.status_code == 503
    assert response.json() == UNAVAILABLE


def test_health_recovers_after_database_returns(
    client: TestClient, app: FastAPI, monkeypatch: pytest.MonkeyPatch
) -> None:
    original = app.state.engine.connect

    def refuse(*_args: object, **_kwargs: object) -> None:
        raise OperationalError("SELECT 1", {}, Exception("database is down"))

    monkeypatch.setattr(app.state.engine, "connect", refuse)
    assert client.get("/api/v1/health").status_code == 503
    monkeypatch.setattr(app.state.engine, "connect", original)
    assert client.get("/api/v1/health").status_code == 200


def test_health_returns_connections_to_pool(client: TestClient, app: FastAPI) -> None:
    pool: Pool = app.state.engine.pool
    for _ in range(25):
        assert client.get("/api/v1/health").status_code == 200
    assert pool.checkedout() == 0  # type: ignore[attr-defined]


def test_health_exposes_no_configuration(tmp_path: Path) -> None:
    missing = (tmp_path / "missing-dir" / "secret-name.db").as_posix()
    apps = [
        create_app(_settings(tmp_path, app_name="Distinctive Name")),
        create_app(_settings(tmp_path, app_name="Distinctive Name", database_url=f"sqlite:///{missing}")),
    ]
    for app in apps:
        with TestClient(app) as client:
            body = client.get("/api/v1/health").text.lower()
        for leaked in ("sqlite", "secret-name", "h.db", "distinctive", "debug", "test", "error", "operational"):
            assert leaked not in body


def test_api_prefix_is_applied(client: TestClient) -> None:
    assert client.get("/health").status_code == 404
    assert client.get("/api/v1/health").status_code == 200


def test_custom_api_prefix_from_settings(tmp_path: Path) -> None:
    with TestClient(create_app(_settings(tmp_path, api_v1_prefix="/api/v9"))) as client:
        assert client.get("/api/v9/health").status_code == 200
        assert client.get("/api/v1/health").status_code == 404


def test_openapi_metadata(client: TestClient) -> None:
    info = client.get("/openapi.json").json()["info"]
    assert info == {
        "title": "Kerala Explorer",
        "version": "0.1.0",
        "description": "Kerala Explorer API — Your Personal Kerala Travel Companion.",
    }
