"""Health-check endpoint (TECHNICAL_DESIGN §C3).

``GET {API_V1_PREFIX}/health``

- ``200 {"status": "ok", "database": "ok", "version": "<app version>"}``
- ``503 {"status": "unavailable", "database": "unavailable", "version": "<app version>"}``

The response never contains configuration values, the database URL or error text.
"""

import logging
from typing import Literal

from fastapi import APIRouter, Request, Response, status
from pydantic import BaseModel
from sqlalchemy import Engine, text
from sqlalchemy.exc import SQLAlchemyError

from app import __version__

logger = logging.getLogger(__name__)

router = APIRouter(tags=["health"])


class HealthResponse(BaseModel):
    """Public health payload."""

    status: Literal["ok", "unavailable"]
    database: Literal["ok", "unavailable"]
    version: str


def database_is_available(engine: Engine) -> bool:
    """Run ``SELECT 1`` on a pooled connection that is always returned to the pool.

    Only SQLAlchemy errors are treated as "unavailable"; anything else is a bug and
    propagates. Error details are logged by type only, so no connection details leak.
    """
    try:
        with engine.connect() as connection:
            connection.execute(text("SELECT 1"))
    except SQLAlchemyError as exc:
        logger.warning("Health check: database unavailable (%s)", type(exc).__name__)
        return False
    return True


@router.get(
    "/health",
    response_model=HealthResponse,
    summary="Service and database health check",
    responses={status.HTTP_503_SERVICE_UNAVAILABLE: {"model": HealthResponse}},
)
def health(request: Request, response: Response) -> HealthResponse:
    """Return 200 when the service and its database are usable, otherwise 503."""
    if database_is_available(request.app.state.engine):
        return HealthResponse(status="ok", database="ok", version=__version__)
    response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
    return HealthResponse(status="unavailable", database="unavailable", version=__version__)
