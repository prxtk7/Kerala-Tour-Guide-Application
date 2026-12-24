"""Configuration loading and validation."""

from pathlib import Path

import pytest

from app.core.config import (
    BACKEND_DIR,
    DEFAULT_DATABASE_URL,
    DEFAULT_ENV_FILE,
    ConfigurationError,
    DatabaseSettings,
    Settings,
    load_database_settings,
    load_settings,
)
from tests.conftest import TEST_JWT_SECRET, TEST_RATE_LIMIT_KEY


@pytest.fixture(autouse=True)
def _secrets(monkeypatch: pytest.MonkeyPatch) -> None:
    """Most configuration tests need valid secrets; secret tests remove them explicitly."""
    monkeypatch.setenv("JWT_SECRET_KEY", TEST_JWT_SECRET)
    monkeypatch.setenv("RATE_LIMIT_HMAC_KEY", TEST_RATE_LIMIT_KEY)


def test_defaults_without_environment() -> None:
    settings = load_settings(_env_file=None)
    assert settings.app_name == "Kerala Explorer"
    assert settings.app_env == "development"
    assert settings.api_v1_prefix == "/api/v1"
    assert settings.database_url == DEFAULT_DATABASE_URL
    assert settings.database_url.startswith("sqlite:///")
    assert settings.debug is False


def test_loads_from_environment_variables(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("APP_NAME", "Explorer From Env")
    monkeypatch.setenv("APP_ENV", "test")
    monkeypatch.setenv("API_V1_PREFIX", "/api/v2")
    monkeypatch.setenv("DATABASE_URL", "sqlite:///:memory:")
    monkeypatch.setenv("DEBUG", "true")

    settings = load_settings(_env_file=None)

    assert settings.app_name == "Explorer From Env"
    assert settings.app_env == "test"
    assert settings.api_v1_prefix == "/api/v2"
    assert settings.database_url == "sqlite:///:memory:"
    assert settings.debug is True


def test_loads_from_env_file(tmp_path: Path) -> None:
    env_file = tmp_path / ".env"
    env_file.write_text("APP_NAME=From File\nDEBUG=true\n", encoding="utf-8")
    settings = load_settings(_env_file=env_file)
    assert settings.app_name == "From File"
    assert settings.debug is True


def test_environment_overrides_env_file(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    env_file = tmp_path / ".env"
    env_file.write_text("APP_NAME=From File\n", encoding="utf-8")
    monkeypatch.setenv("APP_NAME", "From Environment")
    assert load_settings(_env_file=env_file).app_name == "From Environment"


@pytest.mark.parametrize(
    ("variable", "value", "fragment"),
    [
        ("APP_ENV", "staging", "app_env"),
        ("API_V1_PREFIX", "api/v1", "api_v1_prefix"),
        ("API_V1_PREFIX", "/api/v1/", "api_v1_prefix"),
        ("DATABASE_URL", "not a url", "database_url"),
        ("DATABASE_URL", "postgresql://user@localhost/db", "database_url"),
        ("DEBUG", "maybe", "debug"),
        ("APP_NAME", "   ", "app_name"),
    ],
)
def test_invalid_values_raise_clear_error(
    monkeypatch: pytest.MonkeyPatch, variable: str, value: str, fragment: str
) -> None:
    monkeypatch.setenv(variable, value)
    with pytest.raises(ConfigurationError) as excinfo:
        load_settings(_env_file=None)
    message = str(excinfo.value)
    assert message.startswith("Invalid configuration:")
    assert fragment in message


def test_debug_rejected_in_production(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("APP_ENV", "production")
    monkeypatch.setenv("DEBUG", "true")
    with pytest.raises(ConfigurationError, match="DEBUG must be false"):
        load_settings(_env_file=None)


# --------------------------------------------------------------------------- JWT secret


def test_missing_jwt_secret_is_rejected(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("JWT_SECRET_KEY")
    with pytest.raises(ConfigurationError, match="jwt_secret_key"):
        load_settings(_env_file=None)


@pytest.mark.parametrize(
    "secret",
    ["", "   ", "short-secret", "a" * 64, "abababababababababababababababab"],
    ids=["empty", "blank", "too-short", "repeated-char", "two-chars"],
)
def test_weak_jwt_secret_is_rejected(monkeypatch: pytest.MonkeyPatch, secret: str) -> None:
    monkeypatch.setenv("JWT_SECRET_KEY", secret)
    with pytest.raises(ConfigurationError, match="jwt_secret_key") as excinfo:
        load_settings(_env_file=None)
    if secret.strip():
        assert secret not in str(excinfo.value)  # the rejected value is never echoed


def test_jwt_secret_is_masked_in_repr() -> None:
    settings = load_settings(_env_file=None)
    assert TEST_JWT_SECRET not in repr(settings)
    assert TEST_JWT_SECRET not in str(settings.model_dump())
    assert settings.jwt_secret_key.get_secret_value() == TEST_JWT_SECRET


def test_token_lifetimes_load_and_are_bounded(monkeypatch: pytest.MonkeyPatch) -> None:
    settings = load_settings(_env_file=None)
    assert (settings.jwt_access_ttl_minutes, settings.refresh_ttl_days) == (30, 30)
    monkeypatch.setenv("JWT_ACCESS_TTL_MINUTES", "0")
    with pytest.raises(ConfigurationError, match="jwt_access_ttl_minutes"):
        load_settings(_env_file=None)


def test_database_settings_do_not_require_application_secrets(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("JWT_SECRET_KEY")
    monkeypatch.setenv("DATABASE_URL", "sqlite:///:memory:")
    assert load_database_settings(_env_file=None).database_url == "sqlite:///:memory:"


def test_tests_never_fall_back_to_the_default_env_file(tmp_path: Path) -> None:
    # Entry points that build settings without _env_file (the commands, Alembic) must not
    # read backend/.env during tests; the production default itself is unchanged.
    assert DatabaseSettings.model_config["env_file"] is None
    assert Settings.model_config["env_file"] is None
    assert DEFAULT_ENV_FILE == BACKEND_DIR / ".env"
    # An explicit file is still honoured.
    env_file = tmp_path / "explicit.env"
    env_file.write_text("DATABASE_URL=sqlite:///:memory:\n", encoding="utf-8")
    assert load_database_settings(_env_file=env_file).database_url == "sqlite:///:memory:"


# --------------------------------------------------------------------------- rate limiting


def test_missing_rate_limit_hmac_key_is_rejected(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("RATE_LIMIT_HMAC_KEY")
    with pytest.raises(ConfigurationError, match="rate_limit_hmac_key"):
        load_settings(_env_file=None)


def test_rate_limit_key_must_differ_from_jwt_key(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("RATE_LIMIT_HMAC_KEY", TEST_JWT_SECRET)
    with pytest.raises(ConfigurationError, match="must differ from JWT_SECRET_KEY") as excinfo:
        load_settings(_env_file=None)
    assert TEST_JWT_SECRET not in str(excinfo.value)


def test_weak_rate_limit_key_is_rejected(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("RATE_LIMIT_HMAC_KEY", "too-short")
    with pytest.raises(ConfigurationError, match="rate_limit_hmac_key"):
        load_settings(_env_file=None)


def test_rate_limits_are_configurable_as_count_slash_seconds(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("RATE_LIMIT_LOGIN_IP_SHORT", "12/600")
    settings = load_settings(_env_file=None)
    assert settings.rate_limit_login_ip_short == (12, 600)
    assert settings.rate_limit_login_ip_daily == (200, 86400)


@pytest.mark.parametrize("value", ["abc", "10", "0/60", "10/0", "-1/60", "10/999999999", "1.5/60"])
def test_invalid_rate_limit_values_are_rejected(monkeypatch: pytest.MonkeyPatch, value: str) -> None:
    monkeypatch.setenv("RATE_LIMIT_REFRESH_TOKEN", value)
    with pytest.raises(ConfigurationError, match="rate_limit_refresh_token"):
        load_settings(_env_file=None)


def test_resource_protection_defaults() -> None:
    settings = load_settings(_env_file=None)
    assert settings.password_hash_concurrency == 4
    assert settings.password_hash_wait_seconds == 2.0
    assert settings.max_request_body_bytes == 65536
