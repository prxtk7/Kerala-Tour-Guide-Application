"""Database-backed fixed-window rate limiting (TECHNICAL_DESIGN §C2.6).

Design:
- One atomic statement per check:
  ``INSERT … ON CONFLICT (scope, subject_hmac, window_start) DO UPDATE SET count =
  CASE WHEN count >= :cap THEN count ELSE count + 1 END RETURNING count`` with
  ``cap = limit + 1``. The counter is consumed first and then compared with the limit, so
  concurrent requests each receive a distinct count up to the cap; there is no
  check-then-increment race. Exactly ``limit`` requests per window are allowed, and an
  exceeded counter saturates at ``limit + 1`` instead of growing without bound.
- Each statement runs in its own short transaction on its own pooled connection
  (``engine.begin()``), independent of the request's session. A failed login rolls
  back the request session but never the counters.
- Subjects are HMAC-SHA256 digests (``RATE_LIMIT_HMAC_KEY``), never raw values.
- Storage errors always fail closed — a request is never let through because the
  counter store failed. A recognised database availability failure
  (``app.db.availability``, the same classification as the global handler) raises
  ``RateLimitUnavailable`` → 503; any other storage error raises
  ``RateLimitStorageError`` → 500.
- ``RateLimitStore`` is a small protocol so a Redis store can replace the database one.
"""

import hashlib
import hmac
import logging
import math
import time
from collections.abc import Callable, Iterable
from dataclasses import dataclass
from typing import Protocol

from fastapi import status
from sqlalchemy import Engine, case, delete
from sqlalchemy.dialects import postgresql, sqlite
from sqlalchemy.exc import SQLAlchemyError

from app.core.config import RateLimit, Settings
from app.core.errors import ApiError
from app.db.availability import is_database_unavailable
from app.db.models import RateLimitCounter

logger = logging.getLogger(__name__)


class RateLimited(ApiError):
    """429 with the standard envelope. Identical for every scope (no scope disclosed)."""

    def __init__(self, retry_after: int) -> None:
        super().__init__(
            status.HTTP_429_TOO_MANY_REQUESTS,
            "RATE_LIMITED",
            "Too many requests. Try again later.",
            headers={"Retry-After": str(retry_after)},
        )


class RateLimitUnavailable(ApiError):
    """Counter storage failed: refuse the request rather than skip the limit."""

    def __init__(self) -> None:
        super().__init__(
            status.HTTP_503_SERVICE_UNAVAILABLE,
            "SERVICE_UNAVAILABLE",
            "The service is temporarily unavailable. Try again shortly.",
            headers={"Retry-After": "5"},
        )


class RateLimitStorageError(ApiError):
    """Unexpected counter-storage failure: the request is still refused (fail closed)."""

    def __init__(self) -> None:
        super().__init__(
            status.HTTP_500_INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected error."
        )


def _storage_failure(exc: SQLAlchemyError) -> ApiError:
    """Map a counter-store error to the refusal raised instead of it (never a pass)."""
    if is_database_unavailable(exc):
        logger.error("Rate-limit storage unavailable: %s", type(exc).__name__)
        return RateLimitUnavailable()
    logger.error("Rate-limit storage error: %s", type(exc).__name__)
    return RateLimitStorageError()


# --------------------------------------------------------------------------- storage


class RateLimitStore(Protocol):
    def increment(
        self, scope: str, subject: str, window_start: int, window_end: int, cap: int
    ) -> int:
        """Atomically add one to the window's counter, never above ``cap``; return it."""

    def reset(self, scope: str, subject: str) -> None:
        """Delete every window of one counter."""

    def cleanup(self, now: int) -> int:
        """Delete windows that ended at or before ``now``; return how many."""


class DatabaseRateLimitStore:
    """``RateLimitStore`` on the application database (SQLite ≥ 3.35 or PostgreSQL)."""

    def __init__(self, engine: Engine) -> None:
        self._engine = engine
        dialect = engine.dialect.name
        if dialect == "sqlite":
            self._insert = sqlite.insert
        elif dialect == "postgresql":
            self._insert = postgresql.insert
        else:  # pragma: no cover - guarded by settings validation
            raise ValueError(f"Unsupported database for rate limiting: {dialect}")

    def increment(
        self, scope: str, subject: str, window_start: int, window_end: int, cap: int
    ) -> int:
        table = RateLimitCounter.__table__
        current = table.c["count"]
        statement = (
            self._insert(table)
            .values(
                scope=scope,
                subject_hmac=subject,
                window_start=window_start,
                window_end=window_end,
                count=1,
            )
            .on_conflict_do_update(
                index_elements=["scope", "subject_hmac", "window_start"],
                set_={"count": case((current >= cap, current), else_=current + 1)},
            )
            .returning(table.c["count"])
        )
        try:
            with self._engine.begin() as connection:
                return int(connection.execute(statement).scalar_one())
        except SQLAlchemyError as exc:
            raise _storage_failure(exc) from None

    def reset(self, scope: str, subject: str) -> None:
        try:
            with self._engine.begin() as connection:
                connection.execute(
                    delete(RateLimitCounter).where(
                        RateLimitCounter.scope == scope, RateLimitCounter.subject_hmac == subject
                    )
                )
        except SQLAlchemyError as exc:
            raise _storage_failure(exc) from None

    def cleanup(self, now: int) -> int:
        with self._engine.begin() as connection:
            result = connection.execute(
                delete(RateLimitCounter).where(RateLimitCounter.window_end <= now)
            )
            return int(result.rowcount)  # type: ignore[attr-defined]


# --------------------------------------------------------------------------- limiter


@dataclass(frozen=True, slots=True)
class Rule:
    scope: str
    limit: RateLimit


class RateLimiter:
    """Applies rules to HMAC'd subjects. ``clock`` returns Unix seconds (injectable)."""

    def __init__(
        self, store: RateLimitStore, hmac_key: bytes, clock: Callable[[], float] = time.time
    ) -> None:
        self._store = store
        self._key = hmac_key
        self.clock = clock

    def subject(self, kind: str, value: str) -> str:
        message = f"{kind}\x00{value}".encode()
        return hmac.new(self._key, message, hashlib.sha256).hexdigest()

    def hit(self, rule: Rule, kind: str, value: str) -> None:
        """Consume one request; raise ``RateLimited`` if the window's limit is exceeded."""
        now = self.clock()
        window = rule.limit.window_seconds
        window_start = int(now) - int(now) % window
        window_end = window_start + window
        # Saturate at limit + 1: enough to represent "exceeded", bounded for any flood.
        count = self._store.increment(
            rule.scope, self.subject(kind, value), window_start, window_end, rule.limit.count + 1
        )
        if count > rule.limit.count:
            raise RateLimited(retry_after=max(1, math.ceil(window_end - now)))

    def reset(self, rules: Iterable[Rule], kind: str, value: str) -> None:
        subject = self.subject(kind, value)
        for rule in rules:
            self._store.reset(rule.scope, subject)


# --------------------------------------------------------------------------- policy

IP = "ip"
ACCOUNT = "account"
IP_ACCOUNT = "ip-account"
REFRESH_TOKEN = "refresh-token"
USER = "user"


@dataclass(frozen=True, slots=True)
class Policy:
    """The approved limits, built from settings (all configurable)."""

    login_ip_short: Rule
    login_ip_daily: Rule
    login_account_failures_short: Rule
    login_account_failures_daily: Rule
    login_ip_account_failures: Rule
    register_ip_hourly: Rule
    register_ip_daily: Rule
    refresh_token: Rule
    refresh_ip: Rule
    logout_ip: Rule
    itinerary_generate_user: Rule
    itinerary_schedule_user: Rule

    @classmethod
    def from_settings(cls, settings: Settings) -> "Policy":
        return cls(
            login_ip_short=Rule("login_ip_short", settings.rate_limit_login_ip_short),
            login_ip_daily=Rule("login_ip_daily", settings.rate_limit_login_ip_daily),
            login_account_failures_short=Rule(
                "login_account_fail_short", settings.rate_limit_login_account_failures_short
            ),
            login_account_failures_daily=Rule(
                "login_account_fail_daily", settings.rate_limit_login_account_failures_daily
            ),
            login_ip_account_failures=Rule(
                "login_ip_account_fail", settings.rate_limit_login_ip_account_failures
            ),
            register_ip_hourly=Rule("register_ip_hourly", settings.rate_limit_register_ip_hourly),
            register_ip_daily=Rule("register_ip_daily", settings.rate_limit_register_ip_daily),
            refresh_token=Rule("refresh_token", settings.rate_limit_refresh_token),
            refresh_ip=Rule("refresh_ip", settings.rate_limit_refresh_ip),
            logout_ip=Rule("logout_ip", settings.rate_limit_logout_ip),
            itinerary_generate_user=Rule(
                "itinerary_generate_user", settings.rate_limit_itinerary_generate_user
            ),
            itinerary_schedule_user=Rule(
                "itinerary_schedule_user", settings.rate_limit_itinerary_schedule_user
            ),
        )
