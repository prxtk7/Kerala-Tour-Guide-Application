"""Itinerary service units, routing service and transaction behaviour (Phase 7 / M6)."""

from __future__ import annotations

from datetime import date, time
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import func, select

from app.db.models import Category, Destination, DestinationOpeningHours, Itinerary, ItineraryStop
from app.db.models.enums import OpeningHoursStatus, Pace
from app.planner import DEFAULT_CONFIG, IssueCode
from app.reference import District
from app.routing import (
    DEFAULT_PARAMS,
    EngineStatus,
    EstimatorParams,
    GeoPoint,
    LegSource,
    RoutingService,
    estimate_matrix,
)
from app.services import itineraries as itinerary_service
from tests.itinerary_support import (
    ITINERARIES,
    auth,
    body,
    fix_clock,
    generate,
    put_schedule,
    schedule_body,
    seed_category,
    seed_cluster,
    token_for,
)
from tests.test_auth import db, error_code

# --------------------------------------------------------------------------- routing service


def test_routing_service_is_estimator_only() -> None:
    service = RoutingService(DEFAULT_PARAMS)
    points = [GeoPoint(10.0, 76.3), GeoPoint(10.05, 76.35), GeoPoint(9.95, 76.25)]
    result = service.matrix(points)
    assert service.road_routing_available is False
    assert result.engine_status is EngineStatus.DISABLED
    assert result.data_version is None
    assert result.legs == estimate_matrix(points)
    for i, row in enumerate(result.legs):
        for j, leg in enumerate(row):
            if i == j:
                assert leg is None
            else:
                assert leg is not None and leg.source is LegSource.ESTIMATED and leg.route_exists


def test_routing_service_returns_only_requested_pairs() -> None:
    service = RoutingService(DEFAULT_PARAMS)
    points = [GeoPoint(10.0, 76.3), GeoPoint(10.05, 76.35), GeoPoint(9.95, 76.25)]
    legs = service.matrix(points, [(0, 2), (2, 1)]).legs
    present = {(i, j) for i, row in enumerate(legs) for j, leg in enumerate(row) if leg is not None}
    assert present == {(0, 2), (2, 1)}


def test_routing_service_enforces_point_limits() -> None:
    service = RoutingService(DEFAULT_PARAMS)
    with pytest.raises(ValueError):
        service.matrix([GeoPoint(10.0, 76.3)])
    with pytest.raises(ValueError):
        service.matrix([GeoPoint(10.0, 76.3)] * 22)


def test_application_estimator_matches_the_planner_fingerprint() -> None:
    """The estimator constants are part of PlannerConfig (ITINERARY_ENGINE §7.4)."""
    params = EstimatorParams(
        DEFAULT_CONFIG.estimator_circuity_percent, DEFAULT_CONFIG.estimator_avg_speed_kmh
    )
    assert params == DEFAULT_PARAMS


# --------------------------------------------------------------------------- pure helpers


def _destination(typical: int | None, default: int = 60, **kwargs: Any) -> Destination:
    category = Category(code="X", name="X", default_visit_minutes=default)
    return Destination(
        slug="x", name="X", short_description="x", district=District.ERNAKULAM,
        primary_category=category, latitude=10.0, longitude=76.3,
        typical_visit_minutes=typical, source_name="x", name_key="x", search_text="x", **kwargs,
    )


@pytest.mark.parametrize(
    ("typical", "pace", "override", "expected"),
    [
        (60, Pace.MODERATE, None, 60),
        (100, Pace.PACKED, None, 85),
        (10, Pace.PACKED, None, 10),
        (100, Pace.RELAXED, None, 125),
        (480, Pace.RELAXED, None, 600),
        (481, Pace.RELAXED, None, 600),  # round_to_5(601.25) = 600, not capped
        (482, Pace.RELAXED, None, 600),  # round_to_5(602.5) = 605 → 600 (capped)
        (600, Pace.RELAXED, None, 600),  # 750 → 600 (capped)
        (600, Pace.MODERATE, None, 600),
        (None, Pace.MODERATE, None, 90),  # category default
        (60, Pace.RELAXED, 25, 25),  # override replaces the result exactly
    ],
)
def test_visit_minutes(typical: int | None, pace: Pace, override: int | None, expected: int) -> None:
    destination = _destination(typical, default=90)
    assert itinerary_service._visit_minutes(destination, pace, DEFAULT_CONFIG, override) == expected


@pytest.mark.parametrize(
    ("typical", "default", "pace", "override", "capped"),
    [
        (481, 90, Pace.RELAXED, None, False),
        (482, 90, Pace.RELAXED, None, True),
        (600, 90, Pace.RELAXED, None, True),
        (600, 90, Pace.MODERATE, None, False),
        (600, 90, Pace.PACKED, None, False),
        (600, 90, Pace.RELAXED, 600, False),  # a user override is used exactly, never capped
        (600, 90, Pace.RELAXED, 30, False),
        (None, 480, Pace.RELAXED, None, False),  # category defaults (at most 480) reach 600 at most
    ],
)
def test_visit_capped(
    typical: int | None, default: int, pace: Pace, override: int | None, capped: bool
) -> None:
    destination = _destination(typical, default=default)
    assert itinerary_service._visit_capped(destination, pace, DEFAULT_CONFIG, override) is capped
    if capped:
        assert itinerary_service._visit_minutes(destination, pace, DEFAULT_CONFIG, override) == 600


def test_capped_visit_issue_keeps_the_declared_order() -> None:
    stop = ItineraryStop(issues=["HOURS_UNKNOWN", "TRAVEL_TIME_ESTIMATED"])
    itinerary_service._flag_capped_visit(stop)
    assert stop.issues == ["VISIT_DURATION_CAPPED", "HOURS_UNKNOWN", "TRAVEL_TIME_ESTIMATED"]
    assert list(IssueCode).index(IssueCode.VISIT_DURATION_CAPPED) == 1  # after VISIT_DURATION_DEFAULTED


def test_weekly_intervals_only_for_listed_hours() -> None:
    hours = [
        DestinationOpeningHours(day_of_week=3, open_time=time(14, 0), close_time=time(17, 0)),
        DestinationOpeningHours(day_of_week=3, open_time=time(9, 0), close_time=time(12, 0)),
        DestinationOpeningHours(day_of_week=7, open_time=time(9, 0), close_time=time(23, 59)),
    ]
    verified = _destination(60, opening_hours_status=OpeningHoursStatus.VERIFIED, opening_hours=hours)
    intervals = itinerary_service._weekly_intervals(verified)
    assert intervals[2] == ((540, 720), (840, 1020))
    assert intervals[6] == ((540, 1439),)
    assert intervals[0] == ()
    for status in (OpeningHoursStatus.UNKNOWN, OpeningHoursStatus.ALWAYS_OPEN):
        assert itinerary_service._weekly_intervals(_destination(60, opening_hours_status=status)) == ((),) * 7


def test_every_issue_code_has_a_message_and_none_claims_optimality() -> None:
    messages = itinerary_service.issue_messages(DEFAULT_CONFIG)
    assert set(messages) == set(IssueCode)
    for text in [*messages.values(), itinerary_service.PLAN_NOTE]:
        assert "optimal" not in text.lower()
    assert "road-route" in messages[IssueCode.TRAVEL_TIME_ESTIMATED]
    assert "not a road-route duration" in messages[IssueCode.TRAVEL_TIME_ESTIMATED]


def test_day_origins() -> None:
    from app.db.models.enums import TripStyle

    layout = [[1, 2], [], [3], [4]]
    assert itinerary_service._origins(TripStyle.BASE_CAMP, layout) == ["start"] * 4
    assert itinerary_service._origins(TripStyle.TOURING, layout) == ["start", 2, 2, 3]


def test_stored_times_stay_within_the_day() -> None:
    assert itinerary_service._time(0) == time(0, 0)
    assert itinerary_service._time(1439) == time(23, 59)
    with pytest.raises(ValueError):
        itinerary_service._time(1440)


# --------------------------------------------------------------------------- transactions


@pytest.fixture
def api(app: FastAPI, client: TestClient) -> TestClient:
    fix_clock(app)
    seed_category(app)
    return client


def _rows(app: FastAPI) -> tuple[int, int]:
    with db(app) as session:
        return (
            int(session.scalar(select(func.count()).select_from(Itinerary)) or 0),
            int(session.scalar(select(func.count()).select_from(ItineraryStop)) or 0),
        )


def test_database_failure_during_generation_saves_nothing(
    app: FastAPI, api: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    ids = seed_cluster(app, 3)
    token = token_for(api)
    # An out-of-range visit violates the CHECK constraint at commit.
    monkeypatch.setattr(itinerary_service, "_visit_minutes", lambda *args: 700)
    response = api.post(f"{ITINERARIES}/generate", json=body(ids), headers=auth(token))
    assert response.status_code == 500
    assert error_code(response) == "INTERNAL_ERROR"
    assert _rows(app) == (0, 0)


def test_failure_during_a_schedule_save_changes_nothing(
    app: FastAPI, api: TestClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    ids = seed_cluster(app, 3)
    token = token_for(api)
    data = generate(api, token, body(ids, end_date=date(2027, 1, 12).isoformat()))
    before = api.get(f"{ITINERARIES}/{data['id']}", headers=auth(token)).json()

    def broken(*args: Any) -> None:
        raise RuntimeError("simulated failure after stops were detached")

    monkeypatch.setattr(itinerary_service, "_apply_day_plan", broken)
    quiet = TestClient(app, raise_server_exceptions=False)  # no second lifespan
    response = put_schedule(quiet, token, data["id"], schedule_body(data))
    assert response.status_code == 500
    monkeypatch.undo()
    after = api.get(f"{ITINERARIES}/{data['id']}", headers=auth(token)).json()
    assert after == before
    assert after["version"] == 1
