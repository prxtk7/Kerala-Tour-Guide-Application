"""Helpers for itinerary API tests (Phase 7).

Every destination here is a synthetic test record with made-up coordinates inside the Kerala
bounding box; none is real catalogue data (DEVELOPMENT_PLAN Q-19).
"""

from __future__ import annotations

from collections.abc import Callable, Sequence
from dataclasses import dataclass, field
from datetime import date, datetime, time
from typing import Any

from fastapi import FastAPI
from fastapi.testclient import TestClient

from app.api.itineraries import get_clock, get_routing_service
from app.db.models import Category, Destination, DestinationOpeningHours
from app.db.models.enums import OpeningHoursStatus
from app.reference import District
from app.routing import EngineStatus, EstimatorParams, GeoPoint, RoutingMatrix, RoutingService
from app.services.itineraries import IST
from tests.test_auth import API, db, register

ITINERARIES = f"{API}/itineraries"
GENERATE = f"{ITINERARIES}/generate"

# Fixed "now" for tests: Sunday 10 January 2027, 15:10 IST.
NOW = datetime(2027, 1, 10, 15, 10, tzinfo=IST)
TODAY = NOW.date()
MONDAY = date(2027, 1, 11)

START = {"label": "Synthetic start", "latitude": 10.0, "longitude": 76.3}


def auth(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}


def token_for(client: TestClient, email: str = "asha@example.com") -> str:
    return str(register(client, email=email)["tokens"]["access_token"])


def fix_clock(app: FastAPI, now: datetime = NOW) -> None:
    app.dependency_overrides[get_clock] = lambda: (lambda: now)


@dataclass
class RecordingRouting:
    """Mock routing service: records every call; answers with estimates.

    ``engine_status`` mimics what Phase 6 would report (``UNAVAILABLE`` = OSRM down, so the
    service falls back to estimates); ``available`` mimics a working road-routing engine for
    the leg-reuse rule.
    """

    available: bool = False
    engine_status: EngineStatus = EngineStatus.UNAVAILABLE
    calls: list[tuple[list[GeoPoint], list[tuple[int, int]] | None]] = field(default_factory=list)
    inner: RoutingService = field(default_factory=lambda: RoutingService(EstimatorParams()))

    @property
    def road_routing_available(self) -> bool:
        return self.available

    def matrix(
        self, points: Sequence[GeoPoint], pairs: Sequence[tuple[int, int]] | None = None
    ) -> RoutingMatrix:
        self.calls.append((list(points), None if pairs is None else list(pairs)))
        result = self.inner.matrix(points, pairs)
        return RoutingMatrix(result.legs, self.engine_status)


def use_routing(app: FastAPI, routing: Any) -> None:
    app.dependency_overrides[get_routing_service] = lambda: routing


def seed_category(app: FastAPI, code: str = "SYNTHETIC", minutes: int = 60) -> int:
    with db(app) as session:
        category = Category(code=code, name=f"Synthetic {code}", default_visit_minutes=minutes)
        session.add(category)
        session.commit()
        return category.id


def seed_destination(
    app: FastAPI,
    slug: str,
    latitude: float,
    longitude: float,
    *,
    category_code: str = "SYNTHETIC",
    typical_visit_minutes: int | None = 60,
    hours_status: OpeningHoursStatus = OpeningHoursStatus.UNKNOWN,
    hours: Sequence[tuple[int, str, str]] = (),
    is_active: bool = True,
) -> int:
    with db(app) as session:
        category = session.query(Category).filter_by(code=category_code).one()
        destination = Destination(
            slug=slug,
            name=f"Synthetic {slug}",
            short_description="Synthetic test record.",
            district=District.ERNAKULAM,
            primary_category=category,
            categories=[category],
            latitude=latitude,
            longitude=longitude,
            typical_visit_minutes=typical_visit_minutes,
            opening_hours_status=hours_status,
            source_name="Synthetic test fixture",
            name_key=f"synthetic {slug}",
            search_text=f"synthetic {slug}",
            is_active=is_active,
            last_verified_on=(
                date(2026, 10, 1) if hours_status is OpeningHoursStatus.VERIFIED else None
            ),
        )
        for day, open_at, close_at in hours:
            destination.opening_hours.append(
                DestinationOpeningHours(
                    day_of_week=day,
                    open_time=time.fromisoformat(open_at),
                    close_time=time.fromisoformat(close_at),
                )
            )
        session.add(destination)
        session.commit()
        return destination.id


def seed_cluster(app: FastAPI, count: int, **kwargs: Any) -> list[int]:
    """``count`` synthetic destinations a few kilometres around ``START``."""
    ids = []
    for index in range(count):
        latitude = 10.0 + 0.012 * ((index % 5) - 2) + 0.003 * (index // 5)
        longitude = 76.3 + 0.015 * ((index // 5) - 1.5) + 0.002 * (index % 3)
        ids.append(seed_destination(app, f"place-{index:02d}", latitude, longitude, **kwargs))
    return ids


def body(destination_ids: Sequence[int], **overrides: Any) -> dict[str, Any]:
    value: dict[str, Any] = {
        "title": "Synthetic trip",
        "start_date": MONDAY.isoformat(),
        "end_date": MONDAY.isoformat(),
        "default_day_start_time": "09:00",
        "default_day_end_time": "18:00",
        "start_location": dict(START),
        "trip_style": "BASE_CAMP",
        "pace": "MODERATE",
        "destinations": [{"destination_id": i, "priority": "NORMAL"} for i in destination_ids],
    }
    value.update(overrides)
    return value


def generate(client: TestClient, token: str, payload: dict[str, Any]) -> dict[str, Any]:
    response = client.post(GENERATE, json=payload, headers=auth(token))
    assert response.status_code == 201, response.text
    return response.json()


def detail_codes(response: Any) -> list[str]:
    return [detail["code"] for detail in response.json()["error"].get("details", [])]


def schedule_body(itinerary: dict[str, Any], **changes: Any) -> dict[str, Any]:
    """A ``PUT /schedule`` body that reproduces the itinerary's current layout."""
    value: dict[str, Any] = {
        "version": itinerary["version"],
        "days": [
            {
                "day_number": day["day_number"],
                "day_start_time": day["day_start_time"],
                "day_end_time": day["day_end_time"],
                "stop_ids": [stop["stop_id"] for stop in day["stops"]],
                "visit_minutes_overrides": {},
            }
            for day in itinerary["days"]
        ],
        "unscheduled_stop_ids": [item["stop_id"] for item in itinerary["unscheduled"]],
        "removed_stop_ids": [],
    }
    value.update(changes)
    return value


def put_schedule(
    client: TestClient, token: str, itinerary_id: int, payload: dict[str, Any]
) -> Any:
    return client.put(f"{ITINERARIES}/{itinerary_id}/schedule", json=payload, headers=auth(token))


def strip_identity(value: Any) -> Any:
    """Drop row IDs and timestamps, which legitimately differ between two saves."""
    if isinstance(value, dict):
        return {
            key: strip_identity(item)
            for key, item in value.items()
            if key not in ("id", "stop_id", "created_at", "updated_at")
        }
    if isinstance(value, list):
        return [strip_identity(item) for item in value]
    return value


def all_legs(itinerary: dict[str, Any]) -> list[dict[str, Any]]:
    legs = []
    for day in itinerary["days"]:
        legs.extend(stop["leg"] for stop in day["stops"])
        if day["return_leg"] is not None:
            legs.append(day["return_leg"])
    return legs


def minutes(clock: str) -> int:
    hours, mins = clock.split(":")
    return int(hours) * 60 + int(mins)


Factory = Callable[..., Any]
