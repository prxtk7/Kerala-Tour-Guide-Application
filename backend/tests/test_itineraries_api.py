"""Itinerary API (Phase 7 / M6): TECHNICAL_DESIGN §C9; PRODUCT_REQUIREMENTS AC-020 – AC-033.

Travel times come from the estimator-only routing service or a mock of it; nothing here uses
OSRM or the network. Destinations are synthetic test records (Q-19).
"""

from __future__ import annotations

import json
import math
import shutil
import time as wall_clock
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import func, select

from app.api.itineraries import get_planner_config
from app.db.models import Destination, Itinerary, ItineraryDay, ItineraryStop
from app.db.models.enums import OpeningHoursStatus
from app.main import create_app
from app.planner import DEFAULT_CONFIG, IssueCode, PlannerConfig
from app.routing import EngineStatus
from app.services import itineraries as itinerary_service
from app.services.itineraries import IST
from tests.conftest import make_settings, sqlite_url
from tests.itinerary_support import (
    GENERATE,
    ITINERARIES,
    MONDAY,
    TODAY,
    RecordingRouting,
    all_legs,
    auth,
    body,
    detail_codes,
    fix_clock,
    generate,
    minutes,
    put_schedule,
    schedule_body,
    seed_category,
    seed_cluster,
    seed_destination,
    strip_identity,
    token_for,
    use_routing,
)
from tests.test_auth import db, error_code


@pytest.fixture
def api(app: FastAPI, client: TestClient) -> TestClient:
    fix_clock(app)
    seed_category(app)
    return client


@pytest.fixture
def token(api: TestClient) -> str:
    return token_for(api)


def _custom_app(template: Path, tmp_path: Path, **overrides: Any) -> FastAPI:
    path = tmp_path / "custom.db"
    shutil.copyfile(template, path)
    app = create_app(make_settings(sqlite_url(path), **overrides))
    fix_clock(app)
    return app


def _count(app: FastAPI, model: Any) -> int:
    with db(app) as session:
        return int(session.scalar(select(func.count()).select_from(model)) or 0)


def _two_day_base_camp(app: FastAPI, api: TestClient, token: str, count: int = 4) -> dict[str, Any]:
    ids = seed_cluster(app, count)
    payload = body(ids, end_date=(MONDAY + timedelta(days=1)).isoformat())
    return generate(api, token, payload)


# --------------------------------------------------------------------------- generation


def test_generate_returns_201_with_location_and_saved_itinerary(
    app: FastAPI, api: TestClient, token: str
) -> None:
    ids = seed_cluster(app, 3)
    response = api.post(GENERATE, json=body(ids), headers=auth(token))
    assert response.status_code == 201, response.text
    data = response.json()
    assert response.headers["Location"] == f"{ITINERARIES}/{data['id']}"
    assert response.headers["Cache-Control"] == "no-store"
    assert data["version"] == 1
    assert data["algorithm_version"] == DEFAULT_CONFIG.algorithm_version
    assert data["algorithm_version"].startswith("regret2-lns-1.2+")
    assert data["plan_note"] == itinerary_service.PLAN_NOTE
    assert data["start_location"] == {"label": "Synthetic start", "latitude": 10.0, "longitude": 76.3}
    assert data["totals"]["scheduled_stops"] == 3
    assert data["totals"]["unscheduled_stops"] == 0
    stops = data["days"][0]["stops"]
    assert [stop["sequence_number"] for stop in stops] == [1, 2, 3]
    assert {stop["destination"]["id"] for stop in stops} == set(ids)
    # Saved: a second read returns the same object.
    again = api.get(f"{ITINERARIES}/{data['id']}", headers=auth(token))
    assert again.status_code == 200
    assert again.json() == data


def test_every_leg_is_labelled_estimated_and_counted(app: FastAPI, api: TestClient, token: str) -> None:
    data = _two_day_base_camp(app, api, token)
    legs = all_legs(data)
    assert legs, "expected scheduled legs"
    assert {leg["travel_duration_source"] for leg in legs} == {"ESTIMATED"}
    assert data["totals"]["estimated_legs"] == len(legs)
    for day in data["days"]:
        for stop in day["stops"]:
            assert "TRAVEL_TIME_ESTIMATED" in [issue["code"] for issue in stop["issues"]]
        if day["stops"]:
            assert "TRAVEL_TIME_ESTIMATED" in [issue["code"] for issue in day["issues"]]
    messages = {
        issue["message"]
        for day in data["days"]
        for stop in day["stops"]
        for issue in stop["issues"]
        if issue["code"] == "TRAVEL_TIME_ESTIMATED"
    }
    assert messages == {
        "Travel time is estimated from straight-line distance; it is not a road-route duration."
    }
    assert data["feasibility_status"] == "FEASIBLE_WITH_WARNINGS"


def test_times_and_totals_are_consistent(app: FastAPI, api: TestClient, token: str) -> None:
    data = _two_day_base_camp(app, api, token, count=5)
    travel = distance = 0
    for day in data["days"]:
        clock = None
        for stop in day["stops"]:
            leg = stop["leg"]
            travel += leg["travel_minutes"]
            distance += leg["distance_meters"]
            assert leg["travel_minutes"] >= leg["drive_minutes"]  # buffered ≥ raw
            arrival, start, leave = (
                minutes(stop["arrival_time"]),
                minutes(stop["visit_start_time"]),
                minutes(stop["departure_time"]),
            )
            assert start == arrival + stop["wait_minutes"]
            assert leave == start + stop["visit_minutes"]
            if clock is None:
                assert minutes(day["departure_time"]) == start - leg["travel_minutes"]
                assert minutes(day["departure_time"]) >= minutes(day["day_start_time"])
            else:
                assert arrival == clock + leg["travel_minutes"]
            clock = leave
        if day["stops"]:
            back = day["return_leg"]
            travel += back["travel_minutes"]
            distance += back["distance_meters"]
            assert minutes(day["finish_time"]) == clock + back["travel_minutes"]
            assert minutes(day["finish_time"]) <= minutes(day["day_end_time"])
        else:
            assert day["departure_time"] is None and day["finish_time"] is None
    assert data["totals"]["travel_minutes"] == travel
    assert data["totals"]["distance_meters"] == distance


def test_touring_day_starts_at_previous_days_last_stop(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 6, typical_visit_minutes=180)
    payload = body(ids, trip_style="TOURING", end_date=(MONDAY + timedelta(days=2)).isoformat())
    data = generate(api, token, payload)
    assert data["days"][0]["start_point"]["label"] == "Synthetic start"
    previous = None
    for day in data["days"]:
        assert day["return_leg"] is None
        if previous is not None:
            assert day["start_point"]["label"] == previous["destination"]["name"]
            assert day["start_point"]["latitude"] == previous["destination"]["latitude"]
        if day["stops"]:
            previous = day["stops"][-1]


def test_base_camp_days_start_at_the_start_location(app: FastAPI, api: TestClient, token: str) -> None:
    data = _two_day_base_camp(app, api, token)
    for day in data["days"]:
        assert day["start_point"]["label"] == "Synthetic start"


def test_preferences_supply_missing_pace_and_day_window(app: FastAPI, api: TestClient, token: str) -> None:
    response = api.put(
        f"{ITINERARIES.rsplit('/', 1)[0]}/users/me/preferences",
        json={
            "preferred_category_codes": [],
            "pace": "PACKED",
            "default_day_start_time": "10:00",
            "default_day_end_time": "16:00",
        },
        headers=auth(token),
    )
    assert response.status_code == 200, response.text
    ids = seed_cluster(app, 2, typical_visit_minutes=100)
    payload = body(ids)
    for key in ("pace", "default_day_start_time", "default_day_end_time"):
        del payload[key]
    data = generate(api, token, payload)
    assert data["pace"] == "PACKED"
    day = data["days"][0]
    assert (day["day_start_time"], day["day_end_time"]) == ("10:00", "16:00")
    # PACKED: round_to_5(100 × 0.85) = 85.
    assert {stop["visit_minutes"] for stop in day["stops"]} == {85}


def test_request_values_override_preferences(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 1, typical_visit_minutes=100)
    data = generate(api, token, body(ids, pace="RELAXED", default_day_start_time="07:30"))
    assert data["pace"] == "RELAXED"
    assert data["days"][0]["day_start_time"] == "07:30"
    assert data["days"][0]["stops"][0]["visit_minutes"] == 125


def test_day_overrides_replace_the_default_window(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 2)
    tuesday = MONDAY + timedelta(days=1)
    payload = body(
        ids,
        end_date=tuesday.isoformat(),
        day_overrides=[{"date": tuesday.isoformat(), "day_start_time": "13:00", "day_end_time": "19:00"}],
    )
    data = generate(api, token, payload)
    windows = [(day["date"], day["day_start_time"], day["day_end_time"]) for day in data["days"]]
    assert windows == [
        (MONDAY.isoformat(), "09:00", "18:00"),
        (tuesday.isoformat(), "13:00", "19:00"),
    ]


def test_category_default_duration_is_flagged(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 1, typical_visit_minutes=None)
    stop = generate(api, token, body(ids))["days"][0]["stops"][0]
    assert stop["visit_minutes"] == 60  # synthetic category default
    assert stop["destination"]["visit_duration_basis"] == "CATEGORY_DEFAULT"
    assert stop["issues"][0] == {
        "code": "VISIT_DURATION_DEFAULTED",
        "severity": "INFO",
        "message": "Visit duration is the category default, not a value curated for this destination.",
    }


def test_long_relaxed_visit_is_capped_at_the_stored_maximum(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 1, typical_visit_minutes=600)
    payload = body(ids, pace="RELAXED", default_day_start_time="06:00", default_day_end_time="22:00")
    stop = generate(api, token, payload)["days"][0]["stops"][0]
    assert stop["visit_minutes"] == 600  # round_to_5(600 × 1.25) = 750, capped (§B4.10 CHECK)


CAPPED_ISSUE = {
    "code": "VISIT_DURATION_CAPPED",
    "severity": "INFO",
    "message": "The planned visit is limited to 10 hours. The relaxed-pace duration would be longer.",
}


@pytest.mark.parametrize(
    ("typical", "pace", "style", "visit", "capped"),
    [
        (481, "RELAXED", "BASE_CAMP", 600, False),  # round_to_5(601.25) = 600: not capped
        (482, "RELAXED", "BASE_CAMP", 600, True),  # round_to_5(602.5) = 605 → 600
        (600, "RELAXED", "BASE_CAMP", 600, True),  # 750 → 600
        (600, "RELAXED", "TOURING", 600, True),
        (600, "MODERATE", "BASE_CAMP", 600, False),
        (600, "PACKED", "BASE_CAMP", 510, False),
        (120, "RELAXED", "BASE_CAMP", 150, False),
    ],
)
def test_capped_visit_is_disclosed_on_the_scheduled_stop(
    app: FastAPI, api: TestClient, token: str,
    typical: int, pace: str, style: str, visit: int, capped: bool,
) -> None:
    ids = seed_cluster(app, 1, typical_visit_minutes=typical)
    payload = body(ids, pace=pace, trip_style=style,
                   default_day_start_time="06:00", default_day_end_time="22:00")
    data = generate(api, token, payload)
    stop = data["days"][0]["stops"][0]
    assert stop["visit_minutes"] == visit
    found = [issue for issue in stop["issues"] if issue["code"] == "VISIT_DURATION_CAPPED"]
    assert found == ([CAPPED_ISSUE] if capped else [])
    codes = [issue["code"] for issue in stop["issues"]]
    assert codes == sorted(codes, key=list(IssueCode).index)  # declared order kept
    if capped:
        # INFO only: the plan's feasibility is the same as without the cap's issue.
        assert data["feasibility_status"] == "FEASIBLE_WITH_WARNINGS"  # hours unknown, estimated legs


def test_category_default_at_its_maximum_is_never_capped(
    app: FastAPI, api: TestClient, token: str
) -> None:
    seed_category(app, code="LONG", minutes=480)  # the highest default the schema allows
    ids = [seed_destination(app, "long", 10.01, 76.31, category_code="LONG", typical_visit_minutes=None)]
    payload = body(ids, pace="RELAXED", default_day_start_time="06:00", default_day_end_time="22:00")
    stop = generate(api, token, payload)["days"][0]["stops"][0]
    codes = [issue["code"] for issue in stop["issues"]]
    assert stop["visit_minutes"] == 600  # round_to_5(480 × 1.25) = 600 exactly
    assert "VISIT_DURATION_DEFAULTED" in codes
    assert "VISIT_DURATION_CAPPED" not in codes


def test_unscheduled_capped_stop_keeps_no_issues(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 1, typical_visit_minutes=600)
    data = generate(api, token, body(ids, pace="RELAXED"))  # 09:00–18:00: too short for 600 minutes
    assert data["days"][0]["stops"] == []
    assert [item["reason"] for item in data["unscheduled"]] == ["VISIT_LONGER_THAN_DAY"]
    with db(app) as session:
        stop = session.scalars(select(ItineraryStop)).one()
        assert (stop.visit_minutes, stop.issues) == (600, [])


def test_hours_issues_are_reported(app: FastAPI, api: TestClient, token: str) -> None:
    unverified = seed_destination(
        app, "unverified", 10.01, 76.31,
        hours_status=OpeningHoursStatus.UNVERIFIED, hours=[(1, "09:00", "17:00")],
    )
    unknown = seed_destination(app, "unknown", 10.02, 76.29)
    data = generate(api, token, body([unverified, unknown]))
    codes = {
        stop["destination"]["id"]: [issue["code"] for issue in stop["issues"]]
        for stop in data["days"][0]["stops"]
    }
    assert "HOURS_UNVERIFIED" in codes[unverified]
    assert "HOURS_UNKNOWN" in codes[unknown]


def test_verified_hours_are_respected(app: FastAPI, api: TestClient, token: str) -> None:
    afternoon = seed_destination(
        app, "afternoon", 10.01, 76.31,
        hours_status=OpeningHoursStatus.VERIFIED, hours=[(1, "14:00", "17:00")],
    )
    stop = generate(api, token, body([afternoon]))["days"][0]["stops"][0]
    assert minutes(stop["visit_start_time"]) >= 14 * 60
    assert minutes(stop["departure_time"]) <= 17 * 60


def test_none_fitting_still_saves_with_every_stop_unscheduled(
    app: FastAPI, api: TestClient, token: str
) -> None:
    # Verified hours only on Tuesday; the trip is Monday only (AC-023).
    closed = seed_destination(
        app, "closed", 10.01, 76.31,
        hours_status=OpeningHoursStatus.VERIFIED, hours=[(2, "09:00", "17:00")],
    )
    data = generate(api, token, body([closed]))
    assert data["days"][0]["stops"] == []
    assert data["unscheduled"] == [
        {
            "stop_id": data["unscheduled"][0]["stop_id"],
            "destination": data["unscheduled"][0]["destination"],
            "priority": "NORMAL",
            "reason": "CLOSED_ON_ALL_TRIP_DAYS",
        }
    ]
    assert data["totals"]["unscheduled_stops"] == 1
    assert data["feasibility_status"] == "FEASIBLE"
    assert _count(app, Itinerary) == 1


def test_high_priority_is_preferred_when_not_everything_fits(
    app: FastAPI, api: TestClient, token: str
) -> None:
    normal = seed_destination(app, "normal", 10.01, 76.30, typical_visit_minutes=90)
    high = seed_destination(app, "high", 10.0, 76.31, typical_visit_minutes=90)
    payload = body(
        [normal, high],
        default_day_start_time="09:00",
        default_day_end_time="11:30",  # room for one 90-minute visit with travel, not two
        destinations=[
            {"destination_id": normal, "priority": "NORMAL"},
            {"destination_id": high, "priority": "HIGH"},
        ],
    )
    data = generate(api, token, payload)
    assert [stop["destination"]["id"] for stop in data["days"][0]["stops"]] == [high]
    assert data["days"][0]["stops"][0]["priority"] == "HIGH"
    assert [(item["destination"]["id"], item["reason"]) for item in data["unscheduled"]] == [
        (normal, "INSUFFICIENT_TIME")
    ]


# --------------------------------------------------------------------------- "today" rule


def test_trip_starting_today_schedules_nothing_before_now(
    app: FastAPI, api: TestClient, token: str
) -> None:
    """AC-022: generating at 15:10 IST for a trip starting today."""
    ids = seed_cluster(app, 4, typical_visit_minutes=30)
    payload = body(ids, start_date=TODAY.isoformat(), end_date=TODAY.isoformat(),
                   default_day_start_time="08:00", default_day_end_time="20:00")
    day = generate(api, token, payload)["days"][0]
    assert day["stops"], "expected stops after 15:10"
    assert minutes(day["departure_time"]) >= 15 * 60 + 10
    for stop in day["stops"]:
        assert minutes(stop["arrival_time"]) >= 15 * 60 + 10
        assert minutes(stop["visit_start_time"]) >= 15 * 60 + 10
    assert day["day_start_time"] == "08:00"  # the stored window is the user's


def test_trip_starting_today_with_under_an_hour_left_is_empty(
    app: FastAPI, api: TestClient, token: str
) -> None:
    ids = seed_cluster(app, 2)
    fix_clock(app, datetime(2027, 1, 10, 17, 5, tzinfo=IST))
    payload = body(ids, start_date=TODAY.isoformat(), end_date=(TODAY + timedelta(days=1)).isoformat())
    data = generate(api, token, payload)
    first = data["days"][0]
    assert first["stops"] == []
    assert [issue["code"] for issue in first["issues"]] == ["DAY_ALREADY_ENDED"]
    assert first["issues"][0]["severity"] == "INFO"
    assert data["days"][1]["stops"], "day 2 still takes the stops"


def test_trip_not_starting_today_ignores_the_current_time(
    app: FastAPI, api: TestClient, token: str
) -> None:
    ids = seed_cluster(app, 1)
    day = generate(api, token, body(ids))["days"][0]
    assert minutes(day["departure_time"]) < 15 * 60


# --------------------------------------------------------------------------- validation (AC-020)


@pytest.mark.parametrize(
    ("changes", "field", "code"),
    [
        ({"end_date": (MONDAY - timedelta(days=1)).isoformat()}, "end_date", "END_BEFORE_START"),
        ({"end_date": (MONDAY + timedelta(days=14)).isoformat()}, "end_date", "TRIP_TOO_LONG"),
        ({"start_date": (TODAY - timedelta(days=1)).isoformat(),
          "end_date": TODAY.isoformat()}, "start_date", "START_DATE_IN_PAST"),
        ({"start_date": (TODAY + timedelta(days=366)).isoformat(),
          "end_date": (TODAY + timedelta(days=366)).isoformat()}, "start_date", "START_DATE_TOO_FAR"),
        ({"default_day_start_time": "09:00", "default_day_end_time": "10:59"},
         "default_day_end_time", "INVALID_TIME_WINDOW"),
        ({"default_day_start_time": "06:00", "default_day_end_time": "22:01"},
         "default_day_end_time", "INVALID_TIME_WINDOW"),
        ({"default_day_start_time": "18:00", "default_day_end_time": "09:00"},
         "default_day_end_time", "INVALID_TIME_WINDOW"),
        ({"start_location": {"label": "Far away", "latitude": 12.97, "longitude": 77.59 + 0.1}},
         "start_location", "OUTSIDE_SERVICE_AREA"),
        ({"start_location": {"label": "Sea", "latitude": 7.5, "longitude": 76.0}},
         "start_location", "OUTSIDE_SERVICE_AREA"),
        ({"day_overrides": [{"date": (MONDAY + timedelta(days=1)).isoformat(),
                             "day_start_time": "09:00", "day_end_time": "18:00"}]},
         "day_overrides.0.date", "OVERRIDE_OUTSIDE_RANGE"),
        ({"day_overrides": [{"date": MONDAY.isoformat(), "day_start_time": "09:00", "day_end_time": "18:00"},
                            {"date": MONDAY.isoformat(), "day_start_time": "10:00", "day_end_time": "18:00"}]},
         "day_overrides.1.date", "DUPLICATE_OVERRIDE"),
        ({"day_overrides": [{"date": MONDAY.isoformat(), "day_start_time": "09:00", "day_end_time": "10:00"}]},
         "day_overrides.0.day_end_time", "INVALID_TIME_WINDOW"),
    ],
)
def test_generate_validation_codes(
    app: FastAPI, api: TestClient, token: str, changes: dict[str, Any], field: str, code: str
) -> None:
    ids = seed_cluster(app, 1)
    response = api.post(GENERATE, json=body(ids, **changes), headers=auth(token))
    assert response.status_code == 422, response.text
    assert error_code(response) == "VALIDATION_ERROR"
    details = response.json()["error"]["details"]
    assert {"field": field, "code": code} in [{"field": d["field"], "code": d["code"]} for d in details]
    assert _count(app, Itinerary) == 0


def test_too_many_destinations(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 21)
    response = api.post(GENERATE, json=body(ids), headers=auth(token))
    assert response.status_code == 422
    assert detail_codes(response) == ["TOO_MANY_DESTINATIONS"]


def test_duplicate_destinations(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 2)
    response = api.post(GENERATE, json=body([ids[0], ids[1], ids[0]]), headers=auth(token))
    assert response.status_code == 422
    assert detail_codes(response) == ["DUPLICATE_DESTINATION"]


def test_unknown_and_inactive_destinations(app: FastAPI, api: TestClient, token: str) -> None:
    active = seed_cluster(app, 1)[0]
    inactive = seed_destination(app, "inactive", 10.02, 76.31, is_active=False)
    response = api.post(GENERATE, json=body([active, 999_999, inactive]), headers=auth(token))
    assert response.status_code == 422
    details = response.json()["error"]["details"]
    assert [(d["field"], d["code"]) for d in details] == [
        ("destinations.1.destination_id", "UNKNOWN_DESTINATION"),
        ("destinations.2.destination_id", "DESTINATION_INACTIVE"),
    ]
    assert _count(app, Itinerary) == 0


def test_several_problems_are_reported_together(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 1)
    payload = body(
        [ids[0], ids[0]],
        end_date=(MONDAY - timedelta(days=1)).isoformat(),
        default_day_end_time="09:30",
    )
    response = api.post(GENERATE, json=payload, headers=auth(token))
    assert sorted(detail_codes(response)) == [
        "DUPLICATE_DESTINATION", "END_BEFORE_START", "INVALID_TIME_WINDOW"
    ]


@pytest.mark.parametrize(
    "changes",
    [
        {"destinations": []},
        {"title": ""},
        {"title": "   "},
        {"title": "x" * 101},
        {"trip_style": "ROAD_TRIP"},
        {"pace": "FAST"},
        {"default_day_start_time": "9:00"},
        {"default_day_start_time": "24:00"},
        {"start_date": "2027-02-30"},
        {"unexpected": True},
        {"start_location": {"label": "x", "latitude": 10.0}},
        {"start_location": {"label": "x" * 121, "latitude": 10.0, "longitude": 76.3}},
        {"destinations": [{"destination_id": 0, "priority": "HIGH"}]},
        {"destinations": [{"destination_id": 1, "priority": "LOW"}]},
        {"destinations": [{"destination_id": 1}]},
    ],
)
def test_schema_errors_are_422(app: FastAPI, api: TestClient, token: str, changes: dict[str, Any]) -> None:
    ids = seed_cluster(app, 1)
    response = api.post(GENERATE, json=body(ids, **changes), headers=auth(token))
    assert response.status_code == 422, response.text
    assert error_code(response) == "VALIDATION_ERROR"
    assert _count(app, Itinerary) == 0


def test_malformed_json_is_400(api: TestClient, token: str) -> None:
    response = api.post(
        GENERATE, content=b"{not json", headers={**auth(token), "Content-Type": "application/json"}
    )
    assert response.status_code == 400
    assert error_code(response) == "MALFORMED_REQUEST"


# --------------------------------------------------------------------------- determinism (AC-025)


def test_repeated_generation_returns_identical_itineraries(
    app: FastAPI, api: TestClient, token: str
) -> None:
    routing = RecordingRouting()
    use_routing(app, routing)
    ids = seed_cluster(app, 12, typical_visit_minutes=90)
    payload = body(ids, end_date=(MONDAY + timedelta(days=2)).isoformat(), trip_style="TOURING")
    first, second = generate(api, token, payload), generate(api, token, payload)
    assert first["id"] != second["id"]
    assert json.dumps(strip_identity(first), sort_keys=True) == json.dumps(
        strip_identity(second), sort_keys=True
    )


def test_repeated_generation_is_identical_when_the_budget_is_exhausted(
    app: FastAPI, api: TestClient, token: str
) -> None:
    small = PlannerConfig(evaluation_budget=500)
    app.dependency_overrides[get_planner_config] = lambda: small
    ids = seed_cluster(app, 15, typical_visit_minutes=90)
    payload = body(ids, end_date=(MONDAY + timedelta(days=3)).isoformat())
    first, second = generate(api, token, payload), generate(api, token, payload)
    assert first["algorithm_version"] == small.algorithm_version != DEFAULT_CONFIG.algorithm_version
    assert strip_identity(first) == strip_identity(second)


def test_api_result_matches_a_direct_planner_call(app: FastAPI, api: TestClient, token: str) -> None:
    """The API passes the documented inputs to the accepted planner unchanged."""
    from app.planner import DayWindow, HoursStatus, PlanRequest, Priority, StopInput, TripStyle
    from app.planner import Pace as PlannerPace
    from app.planner import RawLeg, build_matrix, plan, visit_minutes
    from app.routing import GeoPoint, estimate_matrix

    ids = seed_cluster(app, 8, typical_visit_minutes=120)
    payload = body(ids, end_date=(MONDAY + timedelta(days=1)).isoformat())
    data = generate(api, token, payload)

    with db(app) as session:
        destinations = [session.get(Destination, i) for i in ids]
    points = [GeoPoint(10.0, 76.3)] + [GeoPoint(d.latitude, d.longitude) for d in destinations]
    legs = estimate_matrix(points)
    raw = [
        [RawLeg(0, 0, True, "ESTIMATED") if leg is None else
         RawLeg(leg.drive_minutes, leg.distance_meters, True, "ESTIMATED") for leg in row]
        for row in legs
    ]
    request = PlanRequest(
        days=(DayWindow(1, 1, 540, 1080), DayWindow(2, 2, 540, 1080)),
        stops=tuple(
            StopInput(f"d{d.id}", d.id, Priority.NORMAL, visit_minutes(120, PlannerPace.MODERATE),
                      False, HoursStatus.UNKNOWN)
            for d in destinations
        ),
        matrix=build_matrix(raw, PlannerPace.MODERATE),
        trip_style=TripStyle.BASE_CAMP,
        pace=PlannerPace.MODERATE,  # selects the comfortable workload target (regret2-lns-1.1)
    )
    expected = plan(request)
    assert data["feasibility_status"] == expected.feasibility_status.value
    assert data["algorithm_version"] == expected.algorithm_version
    for day, planned in zip(data["days"], expected.days, strict=True):
        assert [stop["destination"]["id"] for stop in day["stops"]] == [
            stop.destination_id for stop in planned.stops
        ]
        assert [minutes(stop["arrival_time"]) for stop in day["stops"]] == [
            stop.arrival_min for stop in planned.stops
        ]
        assert [stop["leg"]["travel_minutes"] for stop in day["stops"]] == [
            stop.leg_travel_min for stop in planned.stops
        ]
    assert data["totals"]["travel_minutes"] == expected.metrics.travel_min
    assert data["totals"]["estimated_legs"] == expected.metrics.estimated_legs


# --------------------------------------------------------------------------- routing (AC-029)


def test_routing_unavailable_gives_estimated_legs_only(app: FastAPI, api: TestClient, token: str) -> None:
    routing = RecordingRouting(engine_status=EngineStatus.UNAVAILABLE)
    use_routing(app, routing)
    data = _two_day_base_camp(app, api, token, count=5)
    assert len(routing.calls) == 1
    points, pairs = routing.calls[0]
    assert pairs is None and len(points) == 6  # one matrix: start + 5 destinations
    assert {leg["travel_duration_source"] for leg in all_legs(data)} == {"ESTIMATED"}
    with db(app) as session:
        stored = set(session.scalars(select(ItineraryStop.travel_duration_source)).all())
        returns = set(session.scalars(select(ItineraryDay.return_duration_source)).all())
    assert {value.value for value in stored if value} == {"ESTIMATED"}
    assert {value.value for value in returns if value} == {"ESTIMATED"}


def test_default_routing_service_is_estimator_only(app: FastAPI) -> None:
    from app.routing import GeoPoint, RoutingService

    service = app.state.routing_service
    assert isinstance(service, RoutingService)
    assert service.road_routing_available is False
    result = service.matrix([GeoPoint(10.0, 76.3), GeoPoint(10.1, 76.4)])
    assert result.engine_status is EngineStatus.DISABLED
    assert result.legs[0][1] is not None and result.legs[0][1].source.value == "ESTIMATED"


# --------------------------------------------------------------------------- safety abort (AC-032)


def test_safety_abort_returns_503_and_saves_nothing(
    app: FastAPI, api: TestClient, token: str, monkeypatch: pytest.MonkeyPatch,
    caplog: pytest.LogCaptureFixture,
) -> None:
    monkeypatch.setattr(itinerary_service, "_abort_guard", lambda seconds: (lambda: True))
    ids = seed_cluster(app, 6)
    response = api.post(GENERATE, json=body(ids), headers=auth(token))
    assert response.status_code == 503
    assert error_code(response) == "PLANNER_TIMEOUT"
    assert "id" not in response.json()
    assert _count(app, Itinerary) == 0
    assert _count(app, ItineraryDay) == 0
    assert _count(app, ItineraryStop) == 0
    assert any("Planner safety abort" in record.message for record in caplog.records)


def test_safety_timeout_setting_is_used(migrated_template: Path, tmp_path: Path) -> None:
    app = _custom_app(migrated_template, tmp_path, planner_safety_timeout_seconds=1e-9)
    with TestClient(app) as client:
        seed_category(app)
        ids = seed_cluster(app, 10)
        token = token_for(client)
        response = client.post(GENERATE, json=body(ids), headers=auth(token))
    assert response.status_code == 503
    assert error_code(response) == "PLANNER_TIMEOUT"


# --------------------------------------------------------------------------- reading


def test_list_is_own_newest_first_and_paginated(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 2)
    created = [generate(api, token, body(ids, title=f"Trip {n}"))["id"] for n in range(3)]
    other = token_for(api, "ben@example.com")
    generate(api, other, body(ids, title="Not yours"))

    response = api.get(ITINERARIES, headers=auth(token))
    assert response.status_code == 200
    assert response.headers["Cache-Control"] == "no-store"
    page = response.json()
    assert [item["id"] for item in page["items"]] == list(reversed(created))
    assert (page["page"], page["page_size"], page["total_items"], page["total_pages"]) == (1, 20, 3, 1)
    item = page["items"][0]
    assert set(item) == {
        "id", "title", "start_date", "end_date", "trip_style", "feasibility_status",
        "scheduled_stops", "unscheduled_stops", "updated_at",
    }
    assert (item["scheduled_stops"], item["unscheduled_stops"]) == (2, 0)

    second = api.get(ITINERARIES, params={"page": 2, "page_size": 2}, headers=auth(token)).json()
    assert [item["id"] for item in second["items"]] == [created[0]]
    assert second["total_pages"] == 2
    for params in ({"page": 0}, {"page_size": 0}, {"page_size": 101}, {"page": 1001}):
        assert api.get(ITINERARIES, params=params, headers=auth(token)).status_code == 422


def test_empty_list(api: TestClient, token: str) -> None:
    page = api.get(ITINERARIES, headers=auth(token)).json()
    assert page == {"items": [], "page": 1, "page_size": 20, "total_items": 0, "total_pages": 0}


def test_unknown_itinerary_is_404(api: TestClient, token: str) -> None:
    response = api.get(f"{ITINERARIES}/123456", headers=auth(token))
    assert response.status_code == 404
    assert error_code(response) == "ITINERARY_NOT_FOUND"
    assert response.headers["Cache-Control"] == "no-store"
    for bad in ("0", "abc", "2147483648"):
        assert api.get(f"{ITINERARIES}/{bad}", headers=auth(token)).status_code == 422


def test_deactivated_destination_is_flagged_on_read(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 2)
    data = generate(api, token, body(ids))
    with db(app) as session:
        session.get(Destination, ids[0]).is_active = False  # type: ignore[union-attr]
        session.commit()
    again = api.get(f"{ITINERARIES}/{data['id']}", headers=auth(token)).json()
    by_destination = {
        stop["destination"]["id"]: [issue["code"] for issue in stop["issues"]]
        for stop in again["days"][0]["stops"]
    }
    assert "DESTINATION_INACTIVE" in by_destination[ids[0]]
    assert "DESTINATION_INACTIVE" not in by_destination[ids[1]]
    assert again["feasibility_status"] in ("FEASIBLE_WITH_WARNINGS", "INFEASIBLE")
    # Edits still re-time it.
    response = put_schedule(api, token, data["id"], schedule_body(again))
    assert response.status_code == 200, response.text


def test_deactivation_raises_a_feasible_plan_to_warnings(app: FastAPI, api: TestClient, token: str) -> None:
    """With only INFO issues stored, a deactivated destination still yields a warning."""
    ids = seed_cluster(app, 1)
    data = generate(api, token, body(ids))
    with db(app) as session:
        itinerary = session.get(Itinerary, data["id"])
        assert itinerary is not None
        itinerary.feasibility_status = itinerary.feasibility_status.__class__("FEASIBLE")
        session.get(Destination, ids[0]).is_active = False  # type: ignore[union-attr]
        session.commit()
    detail = api.get(f"{ITINERARIES}/{data['id']}", headers=auth(token)).json()
    listed = api.get(ITINERARIES, headers=auth(token)).json()["items"][0]
    assert detail["feasibility_status"] == listed["feasibility_status"] == "FEASIBLE_WITH_WARNINGS"


# --------------------------------------------------------------------------- rename and delete


def test_rename_keeps_version(app: FastAPI, api: TestClient, token: str) -> None:
    data = generate(api, token, body(seed_cluster(app, 1)))
    response = api.patch(f"{ITINERARIES}/{data['id']}", json={"title": "  New title "}, headers=auth(token))
    assert response.status_code == 200
    renamed = response.json()
    assert renamed["title"] == "New title"
    assert renamed["version"] == data["version"] == 1
    assert renamed["days"] == data["days"]
    for invalid in ({"title": ""}, {"title": "x" * 101}, {"title": "ok", "version": 1}, {}):
        bad = api.patch(f"{ITINERARIES}/{data['id']}", json=invalid, headers=auth(token))
        assert bad.status_code == 422


def test_delete_removes_itinerary_days_and_stops(app: FastAPI, api: TestClient, token: str) -> None:
    data = _two_day_base_camp(app, api, token)
    response = api.delete(f"{ITINERARIES}/{data['id']}", headers=auth(token))
    assert response.status_code == 204
    assert response.content == b""
    assert api.get(f"{ITINERARIES}/{data['id']}", headers=auth(token)).status_code == 404
    assert api.delete(f"{ITINERARIES}/{data['id']}", headers=auth(token)).status_code == 404
    assert (_count(app, Itinerary), _count(app, ItineraryDay), _count(app, ItineraryStop)) == (0, 0, 0)
    assert _count(app, Destination) == 4  # catalogue untouched


# --------------------------------------------------------------------------- authentication and ownership


ENDPOINTS = [
    ("POST", "/generate"),
    ("GET", ""),
    ("GET", "/1"),
    ("PATCH", "/1"),
    ("PUT", "/1/schedule"),
    ("DELETE", "/1"),
]


@pytest.mark.parametrize(("method", "suffix"), ENDPOINTS)
def test_every_endpoint_requires_authentication(api: TestClient, method: str, suffix: str) -> None:
    response = api.request(method, f"{ITINERARIES}{suffix}", json={})
    assert response.status_code == 401
    assert error_code(response) == "TOKEN_MISSING"
    bad = api.request(method, f"{ITINERARIES}{suffix}", json={}, headers={"Authorization": "Bearer nope"})
    assert bad.status_code == 401
    assert error_code(bad) == "TOKEN_INVALID"


def test_other_users_itinerary_is_not_found_everywhere(app: FastAPI, api: TestClient, token: str) -> None:
    """AC-028: user B gets 404 for user A's itinerary; nothing changes."""
    data = _two_day_base_camp(app, api, token)
    other = token_for(api, "ben@example.com")
    url = f"{ITINERARIES}/{data['id']}"
    responses = [
        api.get(url, headers=auth(other)),
        api.patch(url, json={"title": "Mine now"}, headers=auth(other)),
        put_schedule(api, other, data["id"], schedule_body(data)),
        api.delete(url, headers=auth(other)),
    ]
    for response in responses:
        assert response.status_code == 404, response.text
        assert error_code(response) == "ITINERARY_NOT_FOUND"
    assert api.get(ITINERARIES, headers=auth(other)).json()["total_items"] == 0
    assert api.get(url, headers=auth(token)).json() == data


# --------------------------------------------------------------------------- rate limits


def test_generate_and_schedule_are_rate_limited_per_user(migrated_template: Path, tmp_path: Path) -> None:
    app = _custom_app(
        migrated_template,
        tmp_path,
        rate_limit_itinerary_generate_user="2/3600",
        rate_limit_itinerary_schedule_user="1/3600",
    )
    with TestClient(app) as client:
        seed_category(app)
        ids = seed_cluster(app, 2)
        token = token_for(client)
        data = generate(client, token, body(ids))
        invalid = client.post(GENERATE, json={"title": ""}, headers=auth(token))
        assert invalid.status_code == 422  # invalid requests count too
        limited = client.post(GENERATE, json=body(ids), headers=auth(token))
        assert limited.status_code == 429
        assert error_code(limited) == "RATE_LIMITED"
        assert int(limited.headers["Retry-After"]) >= 1
        # Another user has their own allowance.
        other = token_for(client, "ben@example.com")
        assert client.post(GENERATE, json=body(ids), headers=auth(other)).status_code == 201

        assert put_schedule(client, token, data["id"], schedule_body(data)).status_code == 200
        again = put_schedule(client, token, data["id"], schedule_body(data, version=2))
        assert again.status_code == 429
        # Reading is not limited by these scopes.
        assert client.get(f"{ITINERARIES}/{data['id']}", headers=auth(token)).status_code == 200
        assert _count(app, Itinerary) == 2  # while the engine is still open


# --------------------------------------------------------------------------- AC-031


def test_no_response_claims_optimality(app: FastAPI, api: TestClient, token: str) -> None:
    data = _two_day_base_camp(app, api, token)
    ids = [stop["destination"]["id"] for day in data["days"] for stop in day["stops"]]
    texts = [
        json.dumps(data),
        api.get(ITINERARIES, headers=auth(token)).text,
        api.get(f"{ITINERARIES}/{data['id']}", headers=auth(token)).text,
        api.post(GENERATE, json=body(ids, end_date="2026-01-01"), headers=auth(token)).text,
        put_schedule(api, token, data["id"], schedule_body(data, version=99)).text,
    ]
    for text in texts:
        assert "optimal" not in text.lower()
    assert "not a guaranteed best plan" in data["plan_note"]


# --------------------------------------------------------------------------- NFR-008


def test_end_to_end_generation_time_for_20_destinations_over_14_days(
    migrated_template: Path, tmp_path: Path
) -> None:
    """NFR-008: end-to-end p95 ≤ 6 s for 20 destinations over 14 days (development machine).

    Estimator-only: the "one OSRM request" of NFR-008 does not exist until Phase 6.
    """
    app = _custom_app(migrated_template, tmp_path, rate_limit_itinerary_generate_user="100/3600")
    durations = []
    with TestClient(app) as client:
        seed_category(app)
        ids = seed_cluster(app, 20, typical_visit_minutes=120)
        token = token_for(client)
        for style in ("TOURING", "BASE_CAMP"):
            payload = body(ids, end_date=(MONDAY + timedelta(days=13)).isoformat(), trip_style=style)
            for _ in range(5):
                started = wall_clock.perf_counter()
                response = client.post(GENERATE, json=payload, headers=auth(token))
                durations.append(wall_clock.perf_counter() - started)
                assert response.status_code == 201, response.text
                assert response.json()["totals"]["scheduled_stops"] == 20
    durations.sort()
    p95 = durations[math.ceil(0.95 * len(durations)) - 1]
    print(
        f"NFR-008 end-to-end: n={len(durations)} min={durations[0]:.3f}s "
        f"median={durations[len(durations) // 2]:.3f}s p95={p95:.3f}s max={durations[-1]:.3f}s"
    )
    assert p95 <= 6.0
