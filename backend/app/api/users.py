"""User endpoints implemented so far: ``GET /users/me`` (TECHNICAL_DESIGN §C5.1) and the
travel preferences, ``GET``/``PUT /users/me/preferences`` (§C5.5, §C5.6; FR-010, FR-011).

Profile update, password change and account deletion (§C5.2 – §C5.4) come later.
"""

from fastapi import APIRouter

from app.api.auth import user_response
from app.api.deps import CurrentUser, DbSession
from app.schemas.auth import UserResponse
from app.schemas.users import PreferencesResponse, PreferencesUpdate
from app.services import users as users_service

router = APIRouter(prefix="/users", tags=["users"])


@router.get("/me", response_model=UserResponse)
def read_me(user: CurrentUser) -> UserResponse:
    return user_response(user)


@router.get("/me/preferences", response_model=PreferencesResponse)
def read_preferences(user: CurrentUser) -> PreferencesResponse:
    return users_service.preferences_response(user)


@router.put("/me/preferences", response_model=PreferencesResponse)
def replace_preferences(
    update: PreferencesUpdate, user: CurrentUser, db: DbSession
) -> PreferencesResponse:
    return users_service.replace_preferences(db, user, update)
