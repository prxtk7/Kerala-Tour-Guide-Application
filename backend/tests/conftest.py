"""Shared test fixtures.

Tests never read the developer's ``.env``, never touch ``backend/dev.db`` and never
use the network. Every database is a temporary SQLite file.
"""

import secrets
import shutil
from collections.abc import Iterator
from pathlib import Path

import pytest
from alembic import command
from alembic.config import Config
from argon2 import PasswordHasher
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine
from sqlalchemy.orm import Session

from app.core import security
from app.core.config import BACKEND_DIR, DatabaseSettings, Settings, load_settings
from app.db.session import create_db_engine, create_session_factory
from app.main import create_app

CONFIG_ENV_VARS = (
    "APP_NAME",
    "APP_ENV",
    "API_V1_PREFIX",
    "DATABASE_URL",
    "DEBUG",
    "JWT_SECRET_KEY",
    "JWT_ACCESS_TTL_MINUTES",
    "REFRESH_TTL_DAYS",
    "RATE_LIMIT_HMAC_KEY",
    "PASSWORD_HASH_CONCURRENCY",
    "PASSWORD_HASH_WAIT_SECONDS",
    "MAX_REQUEST_BODY_BYTES",
    "IMAGE_BASE_URL",
    "FORWARDED_ALLOW_IPS",
    "RATE_LIMIT_ITINERARY_GENERATE_USER",
    "RATE_LIMIT_ITINERARY_SCHEDULE_USER",
    "PLANNER_SAFETY_TIMEOUT_SECONDS",
)

# Generated per test session; never fixed or real secrets.
TEST_JWT_SECRET = secrets.token_urlsafe(48)
TEST_RATE_LIMIT_KEY = secrets.token_urlsafe(48)


def sqlite_url(path: Path) -> str:
    return f"sqlite:///{path.as_posix()}"


def alembic_config(database_url: str | None = None) -> Config:
    """Alembic config for the project's ``alembic.ini``, optionally pinned to a URL."""
    config = Config(str(BACKEND_DIR / "alembic.ini"))
    config.attributes["configure_logger"] = False
    if database_url is not None:
        config.set_main_option("sqlalchemy.url", database_url)
    return config


@pytest.fixture(scope="session")
def migrated_template(tmp_path_factory: pytest.TempPathFactory) -> Path:
    """One database migrated to head per test session; tests get copies of it."""
    path = tmp_path_factory.mktemp("template") / "template.db"
    command.upgrade(alembic_config(sqlite_url(path)), "head")
    return path


@pytest.fixture
def db_engine(migrated_template: Path, tmp_path: Path) -> Iterator[Engine]:
    """Application engine (foreign keys enforced) on a private copy of the migrated schema."""
    path = tmp_path / "models.db"
    shutil.copyfile(migrated_template, path)
    engine = create_db_engine(sqlite_url(path))
    yield engine
    engine.dispose()


@pytest.fixture
def db_session(db_engine: Engine) -> Iterator[Session]:
    with create_session_factory(db_engine)() as session:
        yield session


@pytest.fixture(autouse=True)
def _isolate_environment(monkeypatch: pytest.MonkeyPatch) -> None:
    """Remove configuration variables inherited from the developer's shell."""
    for name in CONFIG_ENV_VARS:
        monkeypatch.delenv(name, raising=False)


@pytest.fixture(autouse=True)
def _no_default_env_file(monkeypatch: pytest.MonkeyPatch) -> None:
    """Never fall back to the developer's ``backend/.env``.

    Entry points under test (the import and cleanup commands, Alembic's ``env.py``) build
    settings without ``_env_file``, so pydantic-settings would use the class default
    ``DEFAULT_ENV_FILE``. Disable that default for the test only; production is unchanged.
    """
    for settings_class in (DatabaseSettings, Settings):
        monkeypatch.setitem(settings_class.model_config, "env_file", None)


@pytest.fixture(autouse=True)
def _fast_password_hashing(monkeypatch: pytest.MonkeyPatch) -> None:
    """Cheap Argon2id parameters for speed. Production parameters are asserted separately."""
    monkeypatch.setattr(
        security, "PASSWORD_HASHER", PasswordHasher(time_cost=1, memory_cost=1024, parallelism=1)
    )
    monkeypatch.setattr(security, "_dummy_hash", None)


def make_settings(database_url: str, **overrides: object) -> Settings:
    """Test settings: no ``.env`` file, a per-session random JWT secret."""
    overrides.setdefault("app_env", "test")
    overrides.setdefault("jwt_secret_key", TEST_JWT_SECRET)
    overrides.setdefault("rate_limit_hmac_key", TEST_RATE_LIMIT_KEY)
    return load_settings(_env_file=None, database_url=database_url, **overrides)


@pytest.fixture
def settings(migrated_template: Path, tmp_path: Path) -> Settings:
    """Settings pointing at a private copy of the migrated schema."""
    path = tmp_path / "app.db"
    shutil.copyfile(migrated_template, path)
    return make_settings(sqlite_url(path))


@pytest.fixture
def app(settings: Settings) -> FastAPI:
    return create_app(settings)


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    """Client that runs the application's startup and shutdown (lifespan)."""
    with TestClient(app) as test_client:
        yield test_client
