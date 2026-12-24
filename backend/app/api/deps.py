"""Shared FastAPI dependencies: settings, database session, authenticated user,
client address and rate limiting."""

from typing import Annotated

from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.orm import Session

from app.core.config import Settings
from app.db.models import User
from app.db.session import get_db
from app.services import auth as auth_service
from app.services import auth_guard
from app.services.rate_limit import Policy, RateLimiter

# auto_error=False: missing/malformed credentials are reported with the API's own
# error codes (TOKEN_MISSING / TOKEN_INVALID) instead of FastAPI's default 403/401.
_bearer = HTTPBearer(auto_error=False, description="Access token from /auth/login.")


def get_settings_dependency(request: Request) -> Settings:
    settings: Settings = request.app.state.settings
    return settings


DbSession = Annotated[Session, Depends(get_db)]
AppSettings = Annotated[Settings, Depends(get_settings_dependency)]


def get_current_user(
    request: Request,
    db: DbSession,
    settings: AppSettings,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
) -> User:
    """The user identified by the bearer access token. Identity never comes from a body."""
    if credentials is None:
        if request.headers.get("Authorization"):
            raise auth_service.token_invalid()  # present but not "Bearer <token>"
        raise auth_service.token_missing()
    return auth_service.authenticate(db, settings, credentials.credentials)


CurrentUser = Annotated[User, Depends(get_current_user)]


# --------------------------------------------------------------------------- rate limiting


def client_ip(request: Request) -> str:
    """Client address as resolved by the ASGI server.

    Behind a reverse proxy, Uvicorn's ProxyHeadersMiddleware replaces the peer address
    with the right-most untrusted ``X-Forwarded-For`` entry, but only for connections
    from ``--forwarded-allow-ips`` (default 127.0.0.1, ::1). Application code never
    reads forwarded headers itself, so untrusted clients cannot choose their identity.
    """
    return request.client.host if request.client else "unknown"


def get_rate_limiter(request: Request) -> RateLimiter:
    limiter: RateLimiter = request.app.state.rate_limiter
    return limiter


def get_rate_limit_policy(request: Request) -> Policy:
    policy: Policy = request.app.state.rate_limit_policy
    return policy


Limiter = Annotated[RateLimiter, Depends(get_rate_limiter)]
LimitPolicy = Annotated[Policy, Depends(get_rate_limit_policy)]
ClientIp = Annotated[str, Depends(client_ip)]


# IP-scoped limits run as route dependencies, before body validation results are
# reported, so malformed requests are counted as attempts too.


def login_ip_limit(limiter: Limiter, policy: LimitPolicy, ip: ClientIp) -> None:
    auth_guard.limit_login_ip(limiter, policy, ip)


def register_ip_limit(limiter: Limiter, policy: LimitPolicy, ip: ClientIp) -> None:
    auth_guard.limit_register_ip(limiter, policy, ip)


def refresh_ip_limit(limiter: Limiter, policy: LimitPolicy, ip: ClientIp) -> None:
    auth_guard.limit_refresh_ip(limiter, policy, ip)


def logout_ip_limit(limiter: Limiter, policy: LimitPolicy, ip: ClientIp) -> None:
    auth_guard.limit_logout_ip(limiter, policy, ip)
