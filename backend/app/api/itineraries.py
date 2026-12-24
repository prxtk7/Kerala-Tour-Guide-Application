"""Itinerary endpoints (TECHNICAL_DESIGN §C9; FR-050 – FR-064).

All endpoints require authentication and act only on the caller's itineraries; another
user's itinerary is reported as ``404 ITINERARY_NOT_FOUND``. Responses are private and
carry ``Cache-Control: no-store``.

Travel times are estimator-only until Phase 6: every leg is labelled ``ESTIMATED``.
"""

from collections.abc import Callable
from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, Path, Query, Request, Response, status

from app.api.deps import AppSettings, CurrentUser, DbSession, Limiter, LimitPolicy
from app.core.errors import NO_STORE_ERRORS_STATE
from app.planner import DEFAULT_CONFIG, PlannerConfig
from app.routing import MatrixProvider
from app.schemas.itineraries import (
    MAX_ID,
    GenerateRequest,
    ItineraryOut,
    ItineraryPage,
    ScheduleUpdate,
    TitleUpdate,
)
from app.services import itineraries as itinerary_service
from app.services.rate_limit import USER

MAX_PAGE = 1000
NO_STORE = "no-store"


def _no_store_errors(request: Request) -> None:
    setattr(request.state, NO_STORE_ERRORS_STATE, True)


router = APIRouter(
    prefix="/itineraries", tags=["itineraries"], dependencies=[Depends(_no_store_errors)]
)


# --------------------------------------------------------------------------- dependencies


def get_routing_service(request: Request) -> MatrixProvider:
    routing: MatrixProvider = request.app.state.routing_service
    return routing


def get_clock() -> Callable[[], datetime]:
    """Current IST time; overridden in tests to fix "today"."""
    return itinerary_service.now_ist


def get_planner_config() -> PlannerConfig:
    """The planner configuration for new itineraries (``regret2-lns-1.2``: ITINERARY_ENGINE
    §7.8 plus known weekly closures).

    Stored itineraries keep the ``algorithm_version`` they were generated with: retrieval never
    changes it and schedule edits never rewrite it. Edits re-time the submitted order with the
    current Scheduler, which from 1.2 reports a stop placed on a known closed weekday as
    ``CLOSED_ON_DAY`` (a violation shown to the user; the stop is never moved silently)."""
    return DEFAULT_CONFIG


Routing = Annotated[MatrixProvider, Depends(get_routing_service)]
ClockDep = Annotated[Callable[[], datetime], Depends(get_clock)]
Config = Annotated[PlannerConfig, Depends(get_planner_config)]
ItineraryId = Annotated[int, Path(ge=1, le=MAX_ID)]


# Per-user limits (§C2.6) run as route dependencies after authentication and before the
# body is validated, so invalid requests count as attempts too.


def generate_limit(limiter: Limiter, policy: LimitPolicy, user: CurrentUser) -> None:
    limiter.hit(policy.itinerary_generate_user, USER, str(user.id))


def schedule_limit(limiter: Limiter, policy: LimitPolicy, user: CurrentUser) -> None:
    limiter.hit(policy.itinerary_schedule_user, USER, str(user.id))


# --------------------------------------------------------------------------- endpoints


@router.post(
    "/generate",
    response_model=ItineraryOut,
    status_code=status.HTTP_201_CREATED,
    dependencies=[Depends(generate_limit)],
)
def generate_itinerary(
    body: GenerateRequest,
    response: Response,
    user: CurrentUser,
    db: DbSession,
    settings: AppSettings,
    routing: Routing,
    clock: ClockDep,
    config: Config,
) -> ItineraryOut:
    itinerary = itinerary_service.generate(
        db,
        user,
        body,
        routing=routing,
        now=clock(),
        config=config,
        safety_timeout_seconds=settings.planner_safety_timeout_seconds,
    )
    saved = itinerary_service.get_owned(db, user, itinerary.id)
    response.headers["Location"] = f"{settings.api_v1_prefix}/itineraries/{saved.id}"
    response.headers["Cache-Control"] = NO_STORE
    return itinerary_service.to_response(saved, settings.image_base_url, config)


@router.get("", response_model=ItineraryPage)
def list_itineraries(
    response: Response,
    user: CurrentUser,
    db: DbSession,
    page: Annotated[int, Query(ge=1, le=MAX_PAGE)] = 1,
    page_size: Annotated[int, Query(ge=1, le=100)] = 20,
) -> ItineraryPage:
    response.headers["Cache-Control"] = NO_STORE
    return itinerary_service.list_page(db, user, page, page_size)


@router.get("/{itinerary_id}", response_model=ItineraryOut)
def read_itinerary(
    itinerary_id: ItineraryId,
    response: Response,
    user: CurrentUser,
    db: DbSession,
    settings: AppSettings,
    config: Config,
) -> ItineraryOut:
    itinerary = itinerary_service.get_owned(db, user, itinerary_id)
    response.headers["Cache-Control"] = NO_STORE
    return itinerary_service.to_response(itinerary, settings.image_base_url, config)


@router.patch("/{itinerary_id}", response_model=ItineraryOut)
def rename_itinerary(
    itinerary_id: ItineraryId,
    body: TitleUpdate,
    response: Response,
    user: CurrentUser,
    db: DbSession,
    settings: AppSettings,
    config: Config,
) -> ItineraryOut:
    itinerary = itinerary_service.rename(db, user, itinerary_id, body.title)
    response.headers["Cache-Control"] = NO_STORE
    return itinerary_service.to_response(itinerary, settings.image_base_url, config)


@router.put(
    "/{itinerary_id}/schedule",
    response_model=ItineraryOut,
    dependencies=[Depends(schedule_limit)],
)
def update_schedule(
    itinerary_id: ItineraryId,
    body: ScheduleUpdate,
    response: Response,
    user: CurrentUser,
    db: DbSession,
    settings: AppSettings,
    routing: Routing,
    clock: ClockDep,
    config: Config,
) -> ItineraryOut:
    itinerary = itinerary_service.update_schedule(
        db, user, itinerary_id, body, routing=routing, now=clock(), config=config
    )
    response.headers["Cache-Control"] = NO_STORE
    return itinerary_service.to_response(itinerary, settings.image_base_url, config)


@router.delete("/{itinerary_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_itinerary(itinerary_id: ItineraryId, user: CurrentUser, db: DbSession) -> Response:
    itinerary_service.delete(db, user, itinerary_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT, headers={"Cache-Control": NO_STORE})
