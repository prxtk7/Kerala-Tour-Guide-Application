"""Public catalogue endpoints (TECHNICAL_DESIGN §C6, §C7).

Public and read-only: no authentication (an ``Authorization`` header is ignored), no
application-level rate limiter (edge limiting is a deployment requirement, §A9, §C2.6).
Successful responses carry the ``Cache-Control`` value stated per endpoint; error
responses carry ``Cache-Control: no-store``.
"""

import hashlib
import json
from collections.abc import Awaitable, Callable
from typing import Annotated, Any, Literal

from fastapi import APIRouter, Path, Query, Request, Response, status
from fastapi.routing import APIRoute

from app.api.deps import AppSettings, DbSession
from app.core.errors import NO_STORE_ERRORS_STATE, ApiError
from app.reference import District
from app.schemas.catalogue import CategoryOut, DestinationDetail, DestinationPage, DistrictOut
from app.services import catalogue as catalogue_service

CACHE_DISTRICTS = "public, max-age=86400"
CACHE_CATEGORIES = "public, max-age=3600"
CACHE_DESTINATIONS = "public, max-age=300"

MAX_DISTRICT_VALUES = 14
MAX_CATEGORY_VALUES = 20
MAX_QUERY_TERMS = 5
QUERY_MIN_LENGTH = 2
QUERY_MAX_LENGTH = 100
MAX_PAGE = 1000
MAX_DESTINATION_ID = 2_147_483_647
DISTRICT_CODES = frozenset(district.value for district in District)


class CatalogueRoute(APIRoute):
    """Marks the request so every error response from these routes is ``no-store``."""

    def get_route_handler(self) -> Callable[[Request], Awaitable[Response]]:
        handler = super().get_route_handler()

        async def route(request: Request) -> Response:
            setattr(request.state, NO_STORE_ERRORS_STATE, True)
            return await handler(request)

        return route


router = APIRouter(tags=["catalogue"], route_class=CatalogueRoute)


def _validation_error(details: list[dict[str, str]]) -> ApiError:
    return ApiError(
        status.HTTP_422_UNPROCESSABLE_CONTENT,
        "VALIDATION_ERROR",
        "One or more fields are invalid.",
        details=details,
    )


# --------------------------------------------------------------------------- reference data


@router.get("/districts", response_model=list[DistrictOut])
def districts(response: Response) -> list[DistrictOut]:
    response.headers["Cache-Control"] = CACHE_DISTRICTS
    return catalogue_service.list_districts()


@router.get("/categories", response_model=list[CategoryOut])
def categories(response: Response, db: DbSession) -> list[CategoryOut]:
    result = catalogue_service.list_categories(db)
    response.headers["Cache-Control"] = CACHE_CATEGORIES
    return result


# --------------------------------------------------------------------------- destinations


@router.get("/destinations", response_model=DestinationPage)
def list_destinations(
    response: Response,
    db: DbSession,
    settings: AppSettings,
    q: Annotated[str | None, Query(max_length=QUERY_MAX_LENGTH)] = None,
    district: Annotated[list[str] | None, Query()] = None,
    category: Annotated[list[str] | None, Query()] = None,
    sort: Annotated[Literal["name", "district", "visit_duration"], Query()] = "name",
    page: Annotated[int, Query(ge=1, le=MAX_PAGE)] = 1,
    page_size: Annotated[int, Query(ge=1, le=100)] = 20,
) -> DestinationPage:
    details: list[dict[str, str]] = []

    terms: list[str] = []
    if q is not None:
        terms = catalogue_service.query_terms(q)
        folded_length = len(" ".join(terms))
        if folded_length < QUERY_MIN_LENGTH:
            details.append(
                {
                    "field": "q",
                    "code": "QUERY_TOO_SHORT",
                    "message": f"q must contain at least {QUERY_MIN_LENGTH} letters or digits.",
                }
            )
        elif folded_length > QUERY_MAX_LENGTH:
            details.append(
                {
                    "field": "q",
                    "code": "STRING_TOO_LONG",
                    "message": f"q must be at most {QUERY_MAX_LENGTH} characters after folding.",
                }
            )
        elif len(terms) > MAX_QUERY_TERMS:
            details.append(
                {
                    "field": "q",
                    "code": "TOO_MANY_TERMS",
                    "message": f"q may contain at most {MAX_QUERY_TERMS} terms.",
                }
            )

    district_values = list(dict.fromkeys(district or []))
    if len(district_values) > MAX_DISTRICT_VALUES:
        details.append(
            {
                "field": "district",
                "code": "TOO_MANY_VALUES",
                "message": f"At most {MAX_DISTRICT_VALUES} district values.",
            }
        )
    elif any(value not in DISTRICT_CODES for value in district_values):
        details.append(
            {"field": "district", "code": "UNKNOWN_DISTRICT", "message": "Unknown district code."}
        )

    category_values = list(dict.fromkeys(category or []))
    if len(category_values) > MAX_CATEGORY_VALUES:
        details.append(
            {
                "field": "category",
                "code": "TOO_MANY_VALUES",
                "message": f"At most {MAX_CATEGORY_VALUES} category values.",
            }
        )
    elif category_values and catalogue_service.existing_category_codes(
        db, set(category_values)
    ) != set(category_values):
        details.append(
            {"field": "category", "code": "UNKNOWN_CATEGORY", "message": "Unknown category code."}
        )

    if details:
        raise _validation_error(details)

    result = catalogue_service.search_destinations(
        db,
        catalogue_service.DestinationQuery(
            terms=tuple(terms),
            districts=tuple(District(value) for value in district_values),
            categories=tuple(category_values),
            sort=sort,
            page=page,
            page_size=page_size,
        ),
        settings.image_base_url,
    )
    response.headers["Cache-Control"] = CACHE_DESTINATIONS
    return result


def _etag_matches(if_none_match: str | None, etag: str) -> bool:
    """RFC 9110 If-None-Match: ``*`` or any listed tag (weak comparison)."""
    if not if_none_match:
        return False
    candidates = [part.strip() for part in if_none_match.split(",")]
    return any(
        candidate == "*" or candidate.removeprefix("W/") == etag for candidate in candidates
    )


@router.get(
    "/destinations/markers",
    responses={status.HTTP_304_NOT_MODIFIED: {"description": "Not modified (ETag match)."}},
)
def markers(request: Request, db: DbSession) -> Response:
    payload: dict[str, Any] = catalogue_service.marker_payload(db)
    # Same encoding as FastAPI's JSONResponse, so the ETag is the hash of the exact body.
    body = json.dumps(
        payload, ensure_ascii=False, allow_nan=False, indent=None, separators=(",", ":")
    ).encode("utf-8")
    etag = f'"{hashlib.sha256(body).hexdigest()}"'
    headers = {"ETag": etag, "Cache-Control": CACHE_DESTINATIONS}
    if _etag_matches(request.headers.get("If-None-Match"), etag):
        return Response(status_code=status.HTTP_304_NOT_MODIFIED, headers=headers)
    return Response(content=body, media_type="application/json", headers=headers)


@router.get("/destinations/{destination_id}", response_model=DestinationDetail)
def destination_detail(
    response: Response,
    db: DbSession,
    settings: AppSettings,
    destination_id: Annotated[int, Path(ge=1, le=MAX_DESTINATION_ID)],
) -> DestinationDetail:
    detail = catalogue_service.get_destination(db, destination_id, settings.image_base_url)
    if detail is None:
        raise ApiError(
            status.HTTP_404_NOT_FOUND, "DESTINATION_NOT_FOUND", "Destination not found."
        )
    response.headers["Cache-Control"] = CACHE_DESTINATIONS
    return detail
