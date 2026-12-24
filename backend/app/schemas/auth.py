"""Authentication and user schemas (TECHNICAL_DESIGN §C4, §C5.1, §B6)."""

import unicodedata
from datetime import datetime
from typing import Annotated, Literal, Self

from pydantic import (
    AfterValidator,
    BaseModel,
    BeforeValidator,
    ConfigDict,
    Field,
    model_validator,
)
from pydantic_core import PydanticCustomError

from app.core.email import canonical_email

EMAIL_MAX_LENGTH = 254
EMAIL_INPUT_MAX_LENGTH = 320  # raw input bound; the canonical form must fit 254
PASSWORD_MIN_LENGTH = 10
PASSWORD_MAX_LENGTH = 128
DISPLAY_NAME_MAX_LENGTH = 60
REFRESH_TOKEN_MAX_LENGTH = 256


def _strip(value: object) -> object:
    return value.strip() if isinstance(value, str) else value


def _no_control_characters(value: str) -> str:
    if any(unicodedata.category(char) == "Cc" for char in value):
        raise PydanticCustomError("control_characters", "Control characters are not allowed.")
    return value


def _canonical_email(value: str) -> str:
    canonical = canonical_email(value)
    if canonical is None:
        raise PydanticCustomError("invalid_email", "Email address is not valid.")
    return canonical


# Registration stores the canonical form (app.core.email), shared with login and
# rate limiting.
RegistrationEmail = Annotated[
    str,
    BeforeValidator(_strip),
    Field(min_length=1, max_length=EMAIL_INPUT_MAX_LENGTH),
    AfterValidator(_canonical_email),
]
# Login keeps the raw (trimmed) value: canonicalisation happens in the auth guard, and
# an invalid address is simply INVALID_CREDENTIALS, never a validation error.
LoginEmail = Annotated[
    str,
    BeforeValidator(_strip),
    Field(min_length=1, max_length=EMAIL_INPUT_MAX_LENGTH),
]
# Passwords are not trimmed: whitespace is part of the secret.
Password = Annotated[str, Field(min_length=PASSWORD_MIN_LENGTH, max_length=PASSWORD_MAX_LENGTH)]
LoginPassword = Annotated[str, Field(min_length=1, max_length=PASSWORD_MAX_LENGTH)]
DisplayName = Annotated[
    str,
    BeforeValidator(_strip),
    Field(min_length=1, max_length=DISPLAY_NAME_MAX_LENGTH),
    AfterValidator(_no_control_characters),
]
RefreshTokenValue = Annotated[str, Field(min_length=1, max_length=REFRESH_TOKEN_MAX_LENGTH)]


class _Request(BaseModel):
    model_config = ConfigDict(extra="forbid")


class RegisterRequest(_Request):
    email: RegistrationEmail
    password: Password
    display_name: DisplayName

    @model_validator(mode="after")
    def _password_differs_from_email(self) -> Self:
        if self.password.strip().lower() == self.email:
            raise PydanticCustomError("password_equals_email", "Password must not equal the email.")
        return self


class LoginRequest(_Request):
    email: LoginEmail
    password: LoginPassword


class RefreshRequest(_Request):
    refresh_token: RefreshTokenValue


class LogoutRequest(_Request):
    refresh_token: RefreshTokenValue


class TokenResponse(BaseModel):
    access_token: str
    token_type: Literal["bearer"] = "bearer"
    expires_in: int
    refresh_token: str
    refresh_expires_in: int


class UserResponse(BaseModel):
    id: int
    email: str
    display_name: str
    questionnaire_completed: bool
    created_at: datetime


class AuthResponse(BaseModel):
    user: UserResponse
    tokens: TokenResponse


class RefreshResponse(BaseModel):
    tokens: TokenResponse
