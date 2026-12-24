"""Authentication endpoints (TECHNICAL_DESIGN §C4). Thin: logic lives in app.services.

Rate limits (§C2.6): IP-scoped limits run as route dependencies; account- and
token-scoped limits run in ``app.services.auth_guard``. Token-bearing responses carry
``Cache-Control: no-store`` and ``Pragma: no-cache`` (RFC 6749 §5.1).
"""

from fastapi import APIRouter, Depends, Response, status

from app.api.deps import (
    AppSettings,
    ClientIp,
    DbSession,
    LimitPolicy,
    Limiter,
    login_ip_limit,
    logout_ip_limit,
    refresh_ip_limit,
    register_ip_limit,
)
from app.db.models import User
from app.schemas.auth import (
    AuthResponse,
    LoginRequest,
    LogoutRequest,
    RefreshRequest,
    RefreshResponse,
    RegisterRequest,
    TokenResponse,
    UserResponse,
)
from app.services import auth as auth_service
from app.services import auth_guard

router = APIRouter(prefix="/auth", tags=["auth"])


def user_response(user: User) -> UserResponse:
    return UserResponse(
        id=user.id,
        email=user.email,
        display_name=user.display_name,
        questionnaire_completed=user.questionnaire_completed_at is not None,
        created_at=user.created_at,
    )


def token_response(tokens: auth_service.TokenPair) -> TokenResponse:
    return TokenResponse(
        access_token=tokens.access_token,
        expires_in=tokens.expires_in,
        refresh_token=tokens.refresh_token,
        refresh_expires_in=tokens.refresh_expires_in,
    )


def _no_store(response: Response) -> None:
    response.headers["Cache-Control"] = "no-store"
    response.headers["Pragma"] = "no-cache"


@router.post(
    "/register",
    status_code=status.HTTP_201_CREATED,
    response_model=AuthResponse,
    dependencies=[Depends(register_ip_limit)],
)
def register(
    body: RegisterRequest, response: Response, db: DbSession, settings: AppSettings
) -> AuthResponse:
    user, tokens = auth_service.register(
        db, settings, email=body.email, password=body.password, display_name=body.display_name
    )
    _no_store(response)
    return AuthResponse(user=user_response(user), tokens=token_response(tokens))


@router.post("/login", response_model=AuthResponse, dependencies=[Depends(login_ip_limit)])
def login(
    body: LoginRequest,
    response: Response,
    db: DbSession,
    settings: AppSettings,
    limiter: Limiter,
    policy: LimitPolicy,
    ip: ClientIp,
) -> AuthResponse:
    user, tokens = auth_guard.login(
        limiter, policy, db, settings, ip=ip, raw_email=body.email, password=body.password
    )
    _no_store(response)
    return AuthResponse(user=user_response(user), tokens=token_response(tokens))


@router.post("/refresh", response_model=RefreshResponse, dependencies=[Depends(refresh_ip_limit)])
def refresh(
    body: RefreshRequest,
    response: Response,
    db: DbSession,
    settings: AppSettings,
    limiter: Limiter,
    policy: LimitPolicy,
) -> RefreshResponse:
    auth_guard.limit_refresh_token(limiter, policy, body.refresh_token)
    tokens = auth_service.refresh(db, settings, body.refresh_token)
    _no_store(response)
    return RefreshResponse(tokens=token_response(tokens))


@router.post(
    "/logout", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(logout_ip_limit)]
)
def logout(body: LogoutRequest, db: DbSession) -> Response:
    auth_service.logout(db, body.refresh_token)
    return Response(status_code=status.HTTP_204_NO_CONTENT)
