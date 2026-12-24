"""Centralised application configuration loaded from environment variables.

Values are read from the process environment and, if present, from
``backend/.env``. Environment variables take precedence over the file.

``DatabaseSettings`` holds only what database tooling (Alembic) needs, so running
migrations never requires application secrets. ``Settings`` extends it with
everything the API needs, including the JWT signing key, which has **no default**:
the application refuses to start without a sufficiently long key.
"""

import ipaddress
import re
from functools import lru_cache
from pathlib import Path
from typing import Annotated, Any, Literal, NamedTuple
from urllib.parse import urlsplit

from pydantic import (
    BeforeValidator,
    Field,
    SecretStr,
    ValidationError,
    field_validator,
    model_validator,
)
from pydantic_settings import BaseSettings, NoDecode, SettingsConfigDict
from sqlalchemy.engine import make_url
from sqlalchemy.exc import ArgumentError

BACKEND_DIR = Path(__file__).resolve().parents[2]
DEFAULT_ENV_FILE = BACKEND_DIR / ".env"
DEFAULT_DATABASE_URL = f"sqlite:///{(BACKEND_DIR / 'dev.db').as_posix()}"

# 32 characters of token_urlsafe output carry ~190 bits; the deployment checklist
# asks for >= 256 random bits, i.e. secrets.token_urlsafe(32) or longer (43+ chars).
MIN_JWT_SECRET_LENGTH = 32

AppEnvironment = Literal["development", "test", "production"]


_IMAGE_HOST = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*")
_IMAGE_BASE_PATH = re.compile(r"(?:/[A-Za-z0-9._~-]+)*/*")


def _is_ip_address(host: str) -> bool:
    try:
        ipaddress.ip_address(host)
    except ValueError:
        return False
    return True


class ConfigurationError(RuntimeError):
    """Raised when the application configuration is missing or invalid."""


class RateLimit(NamedTuple):
    """``count`` requests per fixed window of ``window_seconds``."""

    count: int
    window_seconds: int


def _parse_rate_limit(value: object) -> object:
    """Accept ``"COUNT/SECONDS"`` (environment form) or an existing pair."""
    if isinstance(value, str):
        count, sep, seconds = value.strip().partition("/")
        if not sep or not count.strip().isdigit() or not seconds.strip().isdigit():
            raise ValueError('must be "COUNT/SECONDS", e.g. "10/900"')
        value = (int(count), int(seconds))
    if isinstance(value, (tuple, list)) and len(value) == 2:
        count_value, window = int(value[0]), int(value[1])
        if not 1 <= count_value <= 1_000_000 or not 1 <= window <= 7 * 86400:
            raise ValueError("count must be 1-1000000 and window 1-604800 seconds")
        return RateLimit(count_value, window)
    raise ValueError('must be "COUNT/SECONDS", e.g. "10/900"')


RateLimitSetting = Annotated[RateLimit, NoDecode, BeforeValidator(_parse_rate_limit)]


def _check_secret(secret: str) -> None:
    if len(secret) < MIN_JWT_SECRET_LENGTH or not secret.strip():
        raise ValueError(
            f"must be at least {MIN_JWT_SECRET_LENGTH} characters; generate one with "
            '`python -c "import secrets; print(secrets.token_urlsafe(48))"`'
        )
    if len(set(secret)) < 8:
        raise ValueError("is not random enough (too few distinct characters)")


class DatabaseSettings(BaseSettings):
    """Settings needed to reach the database (used by Alembic and the application)."""

    model_config = SettingsConfigDict(
        env_file=DEFAULT_ENV_FILE,
        env_file_encoding="utf-8",
        case_sensitive=False,
        extra="ignore",
    )

    database_url: str = DEFAULT_DATABASE_URL

    @field_validator("database_url")
    @classmethod
    def _valid_sqlite_url(cls, value: str) -> str:
        try:
            url = make_url(value)
        except ArgumentError as exc:
            raise ValueError(f"is not a valid SQLAlchemy URL: {exc}") from exc
        if url.get_backend_name() != "sqlite":
            raise ValueError("must be a SQLite URL in this milestone (e.g. sqlite:///./dev.db)")
        return value


class Settings(DatabaseSettings):
    """Application settings. Field names map to upper-case environment variables."""

    app_name: str = "Kerala Explorer"
    app_env: AppEnvironment = "development"
    api_v1_prefix: str = "/api/v1"
    debug: bool = False

    # Authentication (TECHNICAL_DESIGN §C2.2, ADR-010). No default for the secret.
    jwt_secret_key: SecretStr
    jwt_access_ttl_minutes: int = Field(default=30, ge=1, le=1440)
    refresh_ttl_days: int = Field(default=30, ge=1, le=365)

    # Rate limiting (TECHNICAL_DESIGN §C2.6). Dedicated HMAC key for counter subjects;
    # no default, and it must differ from the JWT key.
    rate_limit_hmac_key: SecretStr
    rate_limit_login_ip_short: RateLimitSetting = RateLimit(30, 900)
    rate_limit_login_ip_daily: RateLimitSetting = RateLimit(200, 86400)
    rate_limit_login_account_failures_short: RateLimitSetting = RateLimit(10, 900)
    rate_limit_login_account_failures_daily: RateLimitSetting = RateLimit(50, 86400)
    rate_limit_login_ip_account_failures: RateLimitSetting = RateLimit(5, 60)
    rate_limit_register_ip_hourly: RateLimitSetting = RateLimit(5, 3600)
    rate_limit_register_ip_daily: RateLimitSetting = RateLimit(20, 86400)
    rate_limit_refresh_token: RateLimitSetting = RateLimit(6, 60)
    rate_limit_refresh_ip: RateLimitSetting = RateLimit(300, 3600)
    rate_limit_logout_ip: RateLimitSetting = RateLimit(60, 3600)
    # Itinerary endpoints (Phase 7), per authenticated user.
    rate_limit_itinerary_generate_user: RateLimitSetting = RateLimit(10, 3600)
    rate_limit_itinerary_schedule_user: RateLimitSetting = RateLimit(60, 3600)

    # Planner safety abort (ITINERARY_ENGINE §7.4): a wall-clock limit that only guards
    # against a defect; the deterministic evaluation budget normally ends the search.
    planner_safety_timeout_seconds: float = Field(default=15.0, gt=0, le=120)

    # Resource protection.
    password_hash_concurrency: int = Field(default=4, ge=1, le=64)
    password_hash_wait_seconds: float = Field(default=2.0, ge=0, le=30)
    max_request_body_bytes: int = Field(default=65536, ge=1024, le=10 * 1024 * 1024)

    # Catalogue images (TECHNICAL_DESIGN §B4.5, §C7.1): base URL of application-controlled
    # image storage. ``image_url = IMAGE_BASE_URL + "/" + image_ref``. Unset → no image
    # URLs are returned. Phase 1.4 serves no files itself.
    image_base_url: str | None = None

    @field_validator("app_name")
    @classmethod
    def _app_name_not_blank(cls, value: str) -> str:
        value = value.strip()
        if not value:
            raise ValueError("must not be empty")
        return value

    @field_validator("api_v1_prefix")
    @classmethod
    def _valid_prefix(cls, value: str) -> str:
        value = value.strip()
        if not value.startswith("/") or value == "/" or value.endswith("/"):
            raise ValueError('must start with "/" and must not end with "/" (e.g. "/api/v1")')
        return value

    @field_validator("image_base_url")
    @classmethod
    def _valid_image_base_url(cls, value: str | None) -> str | None:
        if value is None or not value.strip():
            return None
        value = value.strip()
        error = ValueError(
            "must be an absolute http(s) URL (ASCII host name or IP address, optional port "
            "and path) without credentials, query, fragment, backslashes, percent-escapes "
            "or '.'/'..' path segments"
        )
        # Printable ASCII only, and none of the characters that let a browser re-parse
        # the URL differently from this check (WHATWG treats "\" as "/" in http URLs).
        if any(not 0x21 <= ord(char) <= 0x7E for char in value) or any(
            char in value for char in "\\%?#@"
        ):
            raise error
        parsed = urlsplit(value)
        try:
            parsed.port  # noqa: B018 - raises ValueError for a malformed or out-of-range port
        except ValueError:
            raise error from None
        host = parsed.hostname or ""
        if parsed.scheme not in ("http", "https") or not (
            _IMAGE_HOST.fullmatch(host) or _is_ip_address(host)
        ):
            raise error
        segments = parsed.path.split("/")
        if not _IMAGE_BASE_PATH.fullmatch(parsed.path) or any(s in (".", "..") for s in segments):
            raise error
        return value.rstrip("/")

    @field_validator("jwt_secret_key", "rate_limit_hmac_key")
    @classmethod
    def _strong_secret(cls, value: SecretStr) -> SecretStr:
        _check_secret(value.get_secret_value())
        return value

    @model_validator(mode="after")
    def _distinct_secrets(self) -> "Settings":
        if self.jwt_secret_key.get_secret_value() == self.rate_limit_hmac_key.get_secret_value():
            raise ValueError("RATE_LIMIT_HMAC_KEY must differ from JWT_SECRET_KEY")
        return self

    @model_validator(mode="after")
    def _no_debug_in_production(self) -> "Settings":
        if self.app_env == "production" and self.debug:
            raise ValueError("DEBUG must be false when APP_ENV=production")
        return self

    @model_validator(mode="after")
    def _https_images_in_production(self) -> "Settings":
        if (
            self.app_env == "production"
            and self.image_base_url is not None
            and not self.image_base_url.startswith("https://")
        ):
            raise ValueError("IMAGE_BASE_URL must use https when APP_ENV=production")
        return self


def _describe(exc: ValidationError) -> str:
    return "; ".join(
        f"{'.'.join(str(part) for part in error['loc']) or 'settings'}: {error['msg']}"
        for error in exc.errors()
    )


def load_settings(**overrides: Any) -> Settings:
    """Build application settings, converting validation failures into a readable error.

    Error messages never include the submitted values, so secrets are not echoed.
    """
    try:
        return Settings(**overrides)
    except ValidationError as exc:
        raise ConfigurationError(f"Invalid configuration: {_describe(exc)}") from exc


def load_database_settings(**overrides: Any) -> DatabaseSettings:
    """Build database-only settings (no application secrets required)."""
    try:
        return DatabaseSettings(**overrides)
    except ValidationError as exc:
        raise ConfigurationError(f"Invalid configuration: {_describe(exc)}") from exc


@lru_cache
def get_settings() -> Settings:
    """Return the process-wide settings instance."""
    return load_settings()
