"""FastAPI application factory.

Run with ``uvicorn app.main:create_app --factory``. Using a factory (instead of a
module-level ``app``) means importing this module never reads the environment,
which keeps tests isolated from a developer's local ``.env``.
"""

import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app import __version__
from app.api.health import database_is_available
from app.api.router import api_router
from app.core import security
from app.core.body_limit import BodySizeLimitMiddleware
from app.core.config import Settings, get_settings
from app.core.errors import install_error_handling
from app.db.session import create_db_engine, create_session_factory
from app.planner import DEFAULT_CONFIG
from app.routing import EstimatorParams, RoutingService
from app.services.rate_limit import DatabaseRateLimitStore, Policy, RateLimiter

logger = logging.getLogger(__name__)


def create_app(settings: Settings | None = None) -> FastAPI:
    """Build the application. Tests pass explicit settings; production uses the environment."""
    settings = settings or get_settings()

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        # An invalid URL is rejected earlier, by settings validation. An unreachable
        # database does not stop start-up: the process stays up and the health
        # endpoint reports 503 until the database becomes available.
        engine = create_db_engine(settings.database_url, echo=settings.debug)
        app.state.engine = engine
        app.state.session_factory = create_session_factory(engine)
        # Rate-limit counters live in the same database, written on their own
        # connections in short independent transactions.
        app.state.rate_limiter = RateLimiter(
            DatabaseRateLimitStore(engine),
            settings.rate_limit_hmac_key.get_secret_value().encode(),
        )
        app.state.rate_limit_policy = Policy.from_settings(settings)
        # Dummy hash for unknown-email logins is computed now, not on first use.
        security.prime_dummy_hash()
        if not database_is_available(engine):
            logger.warning("Database unavailable at start-up; health will report 503")
        logger.info("%s started (environment=%s)", settings.app_name, settings.app_env)
        try:
            yield
        finally:
            engine.dispose()
            logger.info("%s stopped", settings.app_name)

    is_production = settings.app_env == "production"
    app = FastAPI(
        title=settings.app_name,
        version=__version__,
        description="Kerala Explorer API — Your Personal Kerala Travel Companion.",
        debug=settings.debug,
        lifespan=lifespan,
        docs_url=None if is_production else "/docs",
        redoc_url=None,
        openapi_url=None if is_production else "/openapi.json",
    )
    app.state.settings = settings
    # Estimator-only routing until Phase 6 (OSRM). The estimator constants are the planner
    # configuration's, so they are covered by the algorithm_version fingerprint.
    app.state.routing_service = RoutingService(
        EstimatorParams(
            DEFAULT_CONFIG.estimator_circuity_percent, DEFAULT_CONFIG.estimator_avg_speed_kmh
        )
    )
    # Per-process cap on concurrent Argon2 operations (memory exhaustion protection).
    security.configure_password_hashing(
        concurrency=settings.password_hash_concurrency,
        wait_seconds=settings.password_hash_wait_seconds,
    )
    # Request-body limit (§C2.1). Registered before the request-ID middleware so it ends
    # up *inside* it (see app.core.body_limit for why the order matters).
    app.add_middleware(BodySizeLimitMiddleware, max_bytes=settings.max_request_body_bytes)
    install_error_handling(app)
    app.include_router(api_router, prefix=settings.api_v1_prefix)
    return app
