"""Read-only catalogue queries (TECHNICAL_DESIGN §B7.1, §C6, §C7)."""

from __future__ import annotations

import logging
import math
from dataclasses import dataclass
from typing import Any

from sqlalchemy import Select, func, select
from sqlalchemy.orm import Session, selectinload

from app.core.text import fold
from app.db.models import Category, Destination, destination_categories
from app.db.models.enums import OpeningHoursStatus
from app.reference import DISTRICT_NAMES, District
from app.services.catalogue_csv import is_valid_image_ref
from app.schemas.catalogue import (
    CategoryOut,
    CodeName,
    DestinationDetail,
    DestinationPage,
    DestinationSummary,
    DistrictOut,
    EntryFee,
    ImageOut,
    OpeningPeriod,
    SourceOut,
)

logger = logging.getLogger(__name__)

SORTS = ("name", "district", "visit_duration")
DAYS = range(1, 8)


@dataclass(frozen=True, slots=True)
class DestinationQuery:
    terms: tuple[str, ...] = ()
    districts: tuple[District, ...] = ()
    categories: tuple[str, ...] = ()
    sort: str = "name"
    page: int = 1
    page_size: int = 20


# --------------------------------------------------------------------------- reference data


def list_districts() -> list[DistrictOut]:
    return [DistrictOut(code=code.value, name=name) for code, name in DISTRICT_NAMES.items()]


def list_categories(session: Session) -> list[CategoryOut]:
    rows = session.scalars(select(Category).order_by(Category.display_order, Category.code))
    return [
        CategoryOut(
            code=c.code,
            name=c.name,
            default_visit_minutes=c.default_visit_minutes,
            display_order=c.display_order,
        )
        for c in rows
    ]


def existing_category_codes(session: Session, codes: set[str]) -> set[str]:
    if not codes:
        return set()
    return set(session.scalars(select(Category.code).where(Category.code.in_(codes))))


# --------------------------------------------------------------------------- search


def escape_like(term: str) -> str:
    """Make ``%``, ``_`` and ``\\`` literal for ``LIKE … ESCAPE '\\'``."""
    return term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")


def query_terms(q: str) -> list[str]:
    folded = fold(q)
    return folded.split(" ") if folded else []


def _filtered(query: DestinationQuery) -> Select[Any]:
    statement = select(Destination.id).where(Destination.is_active.is_(True))
    for term in query.terms:
        statement = statement.where(
            Destination.search_text.like(f"%{escape_like(term)}%", escape="\\")
        )
    if query.districts:
        statement = statement.where(Destination.district.in_(query.districts))
    if query.categories:
        statement = statement.where(
            Destination.id.in_(
                select(destination_categories.c.destination_id)
                .join(Category, Category.id == destination_categories.c.category_id)
                .where(Category.code.in_(query.categories))
            )
        )
    return statement


def search_destinations(
    session: Session, query: DestinationQuery, image_base_url: str | None
) -> DestinationPage:
    filtered = _filtered(query).subquery()
    total = int(session.scalar(select(func.count()).select_from(filtered)) or 0)

    primary = Category.__table__.alias("primary_category")
    visit = func.coalesce(Destination.typical_visit_minutes, primary.c.default_visit_minutes)
    order = {
        "name": (Destination.name_key, Destination.id),
        "district": (Destination.district, Destination.name_key, Destination.id),
        "visit_duration": (visit, Destination.name_key, Destination.id),
    }[query.sort]
    statement = (
        select(Destination)
        .join(filtered, filtered.c.id == Destination.id)
        .join(primary, primary.c.id == Destination.primary_category_id)
        .options(selectinload(Destination.categories), selectinload(Destination.primary_category))
        .order_by(*order)
        .limit(query.page_size)
        .offset((query.page - 1) * query.page_size)
    )
    items = [summary(d, image_base_url) for d in session.scalars(statement)]
    return DestinationPage(
        items=items,
        page=query.page,
        page_size=query.page_size,
        total_items=total,
        total_pages=math.ceil(total / query.page_size),
    )


# --------------------------------------------------------------------------- markers


def marker_payload(session: Session) -> dict[str, Any]:
    rows = session.execute(
        select(
            Destination.id,
            Destination.name,
            Destination.latitude,
            Destination.longitude,
            Category.code,
        )
        .join(Category, Category.id == Destination.primary_category_id)
        .where(Destination.is_active.is_(True))
        .order_by(Destination.id)
    )
    return {
        "items": [
            {
                "id": row.id,
                "name": row.name,
                "latitude": row.latitude,
                "longitude": row.longitude,
                "primary_category_code": row.code,
            }
            for row in rows
        ]
    }


# --------------------------------------------------------------------------- mapping


def image_url(image_ref: str | None, image_base_url: str | None) -> str | None:
    """``IMAGE_BASE_URL`` + ``/`` + ``image_ref`` (application-controlled storage only).

    The stored value is re-checked here, not only at import: a row written outside the
    importer (legacy data, manual SQL) with an unsafe path yields no image URL at all.
    """
    if not image_ref or not image_base_url:
        return None
    if not is_valid_image_ref(image_ref):
        logger.warning("Ignoring an invalid stored image_ref (not a safe relative path)")
        return None
    return f"{image_base_url}/{image_ref}"


def _sorted_categories(destination: Destination) -> list[Category]:
    return sorted(destination.categories, key=lambda c: (c.display_order, c.code))


def summary(destination: Destination, image_base_url: str | None) -> DestinationSummary:
    url = image_url(destination.image_ref, image_base_url)
    primary = destination.primary_category
    curated = destination.typical_visit_minutes
    return DestinationSummary(
        id=destination.id,
        slug=destination.slug,
        name=destination.name,
        short_description=destination.short_description,
        district=CodeName(code=destination.district.value, name=DISTRICT_NAMES[destination.district]),
        primary_category=CodeName(code=primary.code, name=primary.name),
        category_codes=[c.code for c in _sorted_categories(destination)],
        latitude=destination.latitude,
        longitude=destination.longitude,
        visit_minutes=curated if curated is not None else primary.default_visit_minutes,
        visit_duration_basis="CURATED" if curated is not None else "CATEGORY_DEFAULT",
        opening_hours_status=destination.opening_hours_status.value,
        image_url=url,
        image_alt_text=destination.image_alt_text if url else None,
        is_active=destination.is_active,
    )


def _opening_hours(
    destination: Destination,
) -> tuple[list[OpeningPeriod], list[int] | None, str | None]:
    """Hours by status (§B5, §C7.4): the four states stay distinct."""
    status = destination.opening_hours_status
    if status in (OpeningHoursStatus.UNKNOWN, OpeningHoursStatus.ALWAYS_OPEN):
        warning = "HOURS_UNKNOWN" if status == OpeningHoursStatus.UNKNOWN else None
        return [], None, warning  # neither closure nor availability inferred
    periods = [
        OpeningPeriod(
            day_of_week=h.day_of_week,
            open_time=h.open_time.strftime("%H:%M"),
            close_time=h.close_time.strftime("%H:%M"),
        )
        for h in sorted(destination.opening_hours, key=lambda h: (h.day_of_week, h.open_time))
    ]
    if status == OpeningHoursStatus.VERIFIED:
        open_days = {p.day_of_week for p in periods}
        return periods, [day for day in DAYS if day not in open_days], None
    # UNVERIFIED: provisional periods; a weekday without periods is NOT closed.
    return periods, None, "HOURS_UNVERIFIED"


def get_destination(
    session: Session, destination_id: int, image_base_url: str | None
) -> DestinationDetail | None:
    destination = session.scalar(
        select(Destination)
        .where(Destination.id == destination_id)
        .options(
            selectinload(Destination.categories),
            selectinload(Destination.primary_category),
            selectinload(Destination.opening_hours),
            selectinload(Destination.known_closures),
        )
    )
    if destination is None:
        return None
    base = summary(destination, image_base_url)
    periods, closed_days, warning = _opening_hours(destination)
    image = (
        ImageOut(
            url=base.image_url,
            alt_text=destination.image_alt_text,
            attribution=destination.image_attribution,
            licence=destination.image_licence,
            source_url=destination.image_source_url,
        )
        if base.image_url
        else None
    )
    return DestinationDetail(
        **base.model_dump(),
        description=destination.description,
        location_text=destination.location_text,
        categories=[CodeName(code=c.code, name=c.name) for c in _sorted_categories(destination)],
        opening_hours=periods,
        closed_days_of_week=closed_days,
        known_closed_days_of_week=sorted(c.day_of_week for c in destination.known_closures),
        opening_hours_warning=warning,
        entry_fee=EntryFee(
            status=destination.entry_fee_status.value,
            domestic_adult_inr=destination.entry_fee_domestic_adult_inr,
            foreign_adult_inr=destination.entry_fee_foreign_adult_inr,
        ),
        website_url=destination.website_url,
        notes=destination.notes,
        image=image,
        source=SourceOut(
            name=destination.source_name,
            url=destination.source_url,
            retrieved_on=destination.source_retrieved_on,
        ),
        last_verified_on=destination.last_verified_on,
    )
