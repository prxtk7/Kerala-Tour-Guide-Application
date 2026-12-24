"""Uniform error envelope (TECHNICAL_DESIGN §C2.4–C2.5).

Every non-2xx response except ``GET /health`` has the shape
``{"error": {"code", "message", "details"?, "request_id"}}``.
"""

import logging
import uuid
from collections.abc import Awaitable, Callable
from typing import Any

from fastapi import FastAPI, Request, status
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, Response
from sqlalchemy.exc import SQLAlchemyError
from starlette.exceptions import HTTPException as StarletteHTTPException

from app.db import availability

logger = logging.getLogger(__name__)

REQUEST_ID_HEADER = "X-Request-ID"

# Set on ``request.state`` by routes whose error responses must not be cached (the
# public catalogue, TECHNICAL_DESIGN §C7): every error response then carries
# ``Cache-Control: no-store``.
NO_STORE_ERRORS_STATE = "no_store_errors"


class ApiError(Exception):
    """An expected failure that maps to an HTTP status and a stable error code."""

    def __init__(
        self,
        status_code: int,
        code: str,
        message: str,
        *,
        details: list[dict[str, Any]] | None = None,
        headers: dict[str, str] | None = None,
    ) -> None:
        super().__init__(message)
        self.status_code = status_code
        self.code = code
        self.message = message
        self.details = details
        self.headers = headers


def _request_id(request: Request) -> str:
    return getattr(request.state, "request_id", None) or uuid.uuid4().hex


def error_response(
    request: Request,
    status_code: int,
    code: str,
    message: str,
    *,
    details: list[dict[str, Any]] | None = None,
    headers: dict[str, str] | None = None,
) -> JSONResponse:
    body: dict[str, Any] = {"code": code, "message": message, "request_id": _request_id(request)}
    if details:
        body["details"] = details
    if getattr(request.state, NO_STORE_ERRORS_STATE, False):
        headers = {**(headers or {}), "Cache-Control": "no-store"}
    return JSONResponse({"error": body}, status_code=status_code, headers=headers)


async def _api_error(request: Request, exc: Exception) -> Response:
    assert isinstance(exc, ApiError)
    return error_response(
        request, exc.status_code, exc.code, exc.message, details=exc.details, headers=exc.headers
    )


async def _validation_error(request: Request, exc: Exception) -> Response:
    assert isinstance(exc, RequestValidationError)
    errors = exc.errors()
    if any(error.get("type") == "json_invalid" for error in errors):
        return error_response(
            request, status.HTTP_400_BAD_REQUEST, "MALFORMED_REQUEST", "Body is not valid JSON."
        )
    details = [
        {
            # Drop the location prefix ("body", "query", ...); input values are never echoed.
            "field": ".".join(str(part) for part in error.get("loc", ())[1:]) or None,
            "code": str(error.get("type", "invalid")).upper(),
            "message": str(error.get("msg", "Invalid value.")),
        }
        for error in errors
    ]
    return error_response(
        request,
        status.HTTP_422_UNPROCESSABLE_CONTENT,
        "VALIDATION_ERROR",
        "One or more fields are invalid.",
        details=details,
    )


_HTTP_CODES = {
    status.HTTP_404_NOT_FOUND: ("NOT_FOUND", "Resource not found."),
    status.HTTP_405_METHOD_NOT_ALLOWED: ("METHOD_NOT_ALLOWED", "Method not allowed."),
    status.HTTP_413_CONTENT_TOO_LARGE: ("PAYLOAD_TOO_LARGE", "Request body is too large."),
}


async def _http_error(request: Request, exc: Exception) -> Response:
    assert isinstance(exc, StarletteHTTPException)
    code, message = _HTTP_CODES.get(exc.status_code, (f"HTTP_{exc.status_code}", "Request failed."))
    return error_response(request, exc.status_code, code, message, headers=exc.headers)


async def _unexpected_error(request: Request, exc: Exception) -> Response:
    logger.error(
        "Unhandled error (request_id=%s): %s", _request_id(request), type(exc).__name__, exc_info=exc
    )
    return error_response(
        request, status.HTTP_500_INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected error."
    )


SERVICE_UNAVAILABLE_MESSAGE = "The service is temporarily unavailable. Try again shortly."
DATABASE_RETRY_AFTER = "5"


async def _database_error(request: Request, exc: Exception) -> Response:
    """Database exceptions not handled by a service (TECHNICAL_DESIGN §C2.5).

    A recognised availability failure → ``503 SERVICE_UNAVAILABLE``; anything else
    (unexpected integrity violation, programming or data error, unrecognised operational
    error) → ``500 INTERNAL_ERROR``. The log records the exception type and its
    classification only — never SQL text or parameters, so no traceback is logged.
    """
    assert isinstance(exc, SQLAlchemyError)
    description = availability.describe(exc)
    if availability.is_database_unavailable(exc):
        logger.error("Database unavailable (request_id=%s): %s", _request_id(request), description)
        return error_response(
            request,
            status.HTTP_503_SERVICE_UNAVAILABLE,
            "SERVICE_UNAVAILABLE",
            SERVICE_UNAVAILABLE_MESSAGE,
            headers={"Retry-After": DATABASE_RETRY_AFTER},
        )
    logger.error("Database error (request_id=%s): %s", _request_id(request), description)
    return error_response(
        request, status.HTTP_500_INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected error."
    )


def install_error_handling(app: FastAPI) -> None:
    """Register the request-ID middleware and the envelope exception handlers."""

    @app.middleware("http")
    async def assign_request_id(
        request: Request, call_next: Callable[[Request], Awaitable[Response]]
    ) -> Response:
        # Generated server-side; a client-supplied value is never trusted or echoed.
        request.state.request_id = uuid.uuid4().hex
        response = await call_next(request)
        response.headers[REQUEST_ID_HEADER] = request.state.request_id
        return response

    app.add_exception_handler(ApiError, _api_error)
    app.add_exception_handler(RequestValidationError, _validation_error)
    app.add_exception_handler(StarletteHTTPException, _http_error)
    app.add_exception_handler(SQLAlchemyError, _database_error)
    app.add_exception_handler(Exception, _unexpected_error)
