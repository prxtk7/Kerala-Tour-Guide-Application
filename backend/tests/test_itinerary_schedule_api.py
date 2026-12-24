"""``PUT /itineraries/{id}/schedule`` (TECHNICAL_DESIGN §C9.6; ITINERARY_ENGINE §7.5;
AC-026, AC-027, AC-030).

The routing service is mocked (``RecordingRouting``) to check which legs an edit requests.
Destinations are synthetic test records (Q-19).
"""

from __future__ import annotations

import copy
from datetime import datetime, timedelta
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import func, select

from app.db.models import Itinerary, ItineraryStop
from app.db.models.enums import OpeningHoursStatus
from app.services import itineraries as itinerary_service
from app.services.itineraries import IST
from tests.itinerary_support import (
    ITINERARIES,
    MONDAY,
    RecordingRouting,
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
    token_for,
    use_routing,
)
from tests.test_auth import db, error_code

START = "start"


@pytest.fixture
def routing(app: FastAPI) -> RecordingRouting:
    recorder = RecordingRouting()
    use_routing(app, recorder)
    return recorder


@pytest.fixture
def api(app: FastAPI, client: TestClient, routing: RecordingRouting) -> TestClient:
    fix_clock(app)
    seed_category(app)
    return client


@pytest.fixture
def token(api: TestClient) -> str:
    return token_for(api)


def _get(api: TestClient, token: str, itinerary_id: int) -> dict[str, Any]:
    response = api.get(f"{ITINERARIES}/{itinerary_id}", headers=auth(token))
    assert response.status_code == 200
    return response.json()


def _layout(itinerary: dict[str, Any]) -> list[list[int]]:
    return [[stop["stop_id"] for stop in day["stops"]] for day in itinerary["days"]]


def _with_layout(itinerary: dict[str, Any], layout: list[list[int]], **changes: Any) -> dict[str, Any]:
    payload = schedule_body(itinerary, **changes)
    for day, stop_ids in zip(payload["days"], layout, strict=True):
        day["stop_ids"] = stop_ids
    return payload


def _legs(layout: list[list[int]], style: str) -> set[tuple[Any, Any]]:
    """Legs a layout needs (ITINERARY_ENGINE §7.5 step 1), as (origin, destination) stop IDs."""
    legs: set[tuple[Any, Any]] = set()
    previous: Any = START
    for sequence in layout:
        origin = START if style == "BASE_CAMP" else previous
        for stop_id in sequence:
            legs.add((origin, stop_id))
            origin = stop_id
        if sequence and style == "BASE_CAMP":
            legs.add((sequence[-1], START))
        if sequence and style == "TOURING":
            previous = sequence[-1]
    return legs


def _requested(routing: RecordingRouting, layout: list[list[int]]) -> set[tuple[Any, Any]]:
    """The last routing call's pairs, translated to stop IDs (points = start + stops in order)."""
    points, pairs = routing.calls[-1]
    order: list[Any] = [START] + [stop_id for sequence in layout for stop_id in sequence]
    assert len(points) == len(order)
    assert pairs is not None
    return {(order[i], order[j]) for i, j in pairs}


def _generated(
    app: FastAPI, api: TestClient, token: str, style: str = "BASE_CAMP", count: int = 4
) -> dict[str, Any]:
    ids = seed_cluster(app, count, typical_visit_minutes=60)
    payload = body(ids, trip_style=style, end_date=(MONDAY + timedelta(days=1)).isoformat())
    data = generate(api, token, payload)
    assert max(len(day["stops"]) for day in data["days"]) >= 2
    return data


def _stops(app: FastAPI) -> int:
    with db(app) as session:
        return int(session.scalar(select(func.count()).select_from(ItineraryStop)) or 0)


# --------------------------------------------------------------------------- re-timing


def test_resubmitting_the_same_schedule_requests_no_legs(
    app: FastAPI, api: TestClient, token: str, routing: RecordingRouting
) -> None:
    data = _generated(app, api, token)
    assert len(routing.calls) == 1  # generation
    response = put_schedule(api, token, data["id"], schedule_body(data))
    assert response.status_code == 200, response.text
    edited = response.json()
    assert len(routing.calls) == 1  # every leg reused
    assert edited["version"] == 2
    assert edited["days"] == data["days"]
    assert edited["totals"] == data["totals"]
    assert edited["feasibility_status"] == data["feasibility_status"]
    assert response.headers["Cache-Control"] == "no-store"


@pytest.mark.parametrize("style", ["BASE_CAMP", "TOURING"])
def test_moving_one_stop_requests_only_the_changed_legs(
    app: FastAPI, api: TestClient, token: str, routing: RecordingRouting, style: str
) -> None:
    """AC-030 with a mocked routing service."""
    data = _generated(app, api, token, style)
    old = _layout(data)
    source = max(range(len(old)), key=lambda d: len(old[d]))
    target = 1 - source
    new = copy.deepcopy(old)
    moved = new[source].pop(0)
    new[target].append(moved)

    response = put_schedule(api, token, data["id"], _with_layout(data, new))
    assert response.status_code == 200, response.text
    assert len(routing.calls) == 2  # generation + exactly one request for the edit
    expected = _legs(new, style) - _legs(old, style)
    assert expected, "the move must change some legs"
    assert _requested(routing, new) == expected
    assert _layout(response.json()) == new


def test_estimated_legs_are_re_requested_when_road_routing_is_available(
    app: FastAPI, api: TestClient, token: str, routing: RecordingRouting
) -> None:
    """ITINERARY_ENGINE §7.5 step 2: estimated legs are upgraded once routing exists (Phase 6)."""
    data = _generated(app, api, token)
    routing.available = True
    response = put_schedule(api, token, data["id"], schedule_body(data))
    assert response.status_code == 200
    assert _requested(routing, _layout(data)) == _legs(_layout(data), "BASE_CAMP")


def test_reordered_day_keeps_the_submitted_order_and_is_re_timed(
    app: FastAPI, api: TestClient, token: str
) -> None:
    """AC-026 (order kept, times recalculated)."""
    data = _generated(app, api, token, count=4)
    layout = _layout(data)
    day = max(range(len(layout)), key=lambda d: len(layout[d]))
    reordered = copy.deepcopy(layout)
    reordered[day].reverse()
    response = put_schedule(api, token, data["id"], _with_layout(data, reordered))
    assert response.status_code == 200
    edited = response.json()
    assert _layout(edited) == reordered
    stops = edited["days"][day]["stops"]
    assert [stop["sequence_number"] for stop in stops] == list(range(1, len(stops) + 1))
    assert [stop["arrival_time"] for stop in stops] != [
        stop["arrival_time"] for stop in data["days"][day]["stops"]
    ]
    clock = minutes(edited["days"][day]["departure_time"])
    for stop in stops:
        assert minutes(stop["arrival_time"]) == clock + stop["leg"]["travel_minutes"]
        clock = minutes(stop["departure_time"])
    assert edited["totals"]["travel_minutes"] == sum(
        stop["leg"]["travel_minutes"] for d in edited["days"] for stop in d["stops"]
    ) + sum(d["return_leg"]["travel_minutes"] for d in edited["days"] if d["return_leg"])
    assert _get(api, token, data["id"]) == edited  # saved


def test_violations_are_saved_with_infeasible_status(app: FastAPI, api: TestClient, token: str) -> None:
    """AC-026 (feasibility reflects the worst severity); the order is never corrected."""
    monday_only = seed_destination(
        app, "monday-only", 10.01, 76.31,
        hours_status=OpeningHoursStatus.VERIFIED, hours=[(1, "09:00", "17:00")],
    )
    other = seed_destination(app, "other", 10.02, 76.29)
    payload = body([monday_only, other], end_date=(MONDAY + timedelta(days=1)).isoformat())
    data = generate(api, token, payload)
    stop_id = next(
        stop["stop_id"] for day in data["days"] for stop in day["stops"]
        if stop["destination"]["id"] == monday_only
    )
    layout = [[s for s in day if s != stop_id] for day in _layout(data)]
    layout[1].insert(0, stop_id)  # Tuesday: closed
    response = put_schedule(api, token, data["id"], _with_layout(data, layout))
    assert response.status_code == 200
    edited = response.json()
    assert edited["feasibility_status"] == "INFEASIBLE"
    moved = edited["days"][1]["stops"][0]
    assert moved["stop_id"] == stop_id
    assert {
        "code": "CLOSED_ON_DAY",
        "severity": "VIOLATION",
        "message": "The destination is closed on this day.",
    } in moved["issues"]
    assert _get(api, token, data["id"])["feasibility_status"] == "INFEASIBLE"
    listed = api.get(ITINERARIES, headers=auth(token)).json()["items"][0]
    assert listed["feasibility_status"] == "INFEASIBLE"


def test_day_windows_are_replaced(app: FastAPI, api: TestClient, token: str) -> None:
    data = _generated(app, api, token)
    payload = schedule_body(data)
    payload["days"][0]["day_start_time"] = "11:00"
    payload["days"][0]["day_end_time"] = "20:00"
    edited = put_schedule(api, token, data["id"], payload).json()
    first = edited["days"][0]
    assert (first["day_start_time"], first["day_end_time"]) == ("11:00", "20:00")
    if first["stops"]:
        assert minutes(first["departure_time"]) >= 11 * 60


def test_window_too_short_for_the_stops_is_reported_not_corrected(
    app: FastAPI, api: TestClient, token: str
) -> None:
    data = _generated(app, api, token)
    payload = schedule_body(data)
    busiest = max(range(len(payload["days"])), key=lambda d: len(payload["days"][d]["stop_ids"]))
    payload["days"][busiest]["day_start_time"] = "09:00"
    payload["days"][busiest]["day_end_time"] = "11:00"
    edited = put_schedule(api, token, data["id"], payload).json()
    day = edited["days"][busiest]
    assert [stop["stop_id"] for stop in day["stops"]] == payload["days"][busiest]["stop_ids"]
    assert "DAY_WINDOW_EXCEEDED" in [issue["code"] for issue in day["issues"]]
    assert edited["feasibility_status"] == "INFEASIBLE"


# --------------------------------------------------------------------------- overrides, unscheduling, removal


def test_visit_overrides_set_keep_and_clear(app: FastAPI, api: TestClient, token: str) -> None:
    data = _generated(app, api, token)
    layout = _layout(data)
    day = next(d for d in range(len(layout)) if layout[d])
    stop_id = layout[day][0]

    payload = schedule_body(data)
    payload["days"][day]["visit_minutes_overrides"] = {str(stop_id): 45}
    edited = put_schedule(api, token, data["id"], payload).json()
    stop = edited["days"][day]["stops"][0]
    assert (stop["visit_minutes"], stop["visit_minutes_override"]) == (45, 45)
    assert minutes(stop["departure_time"]) == minutes(stop["visit_start_time"]) + 45

    kept = put_schedule(api, token, data["id"], schedule_body(edited)).json()  # key absent
    assert kept["days"][day]["stops"][0]["visit_minutes_override"] == 45

    payload = schedule_body(kept)
    payload["days"][day]["visit_minutes_overrides"] = {str(stop_id): None}
    cleared = put_schedule(api, token, data["id"], payload).json()
    stop = cleared["days"][day]["stops"][0]
    assert (stop["visit_minutes"], stop["visit_minutes_override"]) == (60, None)
    assert cleared["version"] == 4


def test_override_replaces_a_defaulted_duration(app: FastAPI, api: TestClient, token: str) -> None:
    ids = seed_cluster(app, 1, typical_visit_minutes=None)
    data = generate(api, token, body(ids))
    stop = data["days"][0]["stops"][0]
    assert "VISIT_DURATION_DEFAULTED" in [issue["code"] for issue in stop["issues"]]
    payload = schedule_body(data)
    payload["days"][0]["visit_minutes_overrides"] = {str(stop["stop_id"]): 30}
    edited = put_schedule(api, token, data["id"], payload).json()
    codes = [issue["code"] for issue in edited["days"][0]["stops"][0]["issues"]]
    assert "VISIT_DURATION_DEFAULTED" not in codes


def _capped_count(stop: dict[str, Any]) -> int:
    return [issue["code"] for issue in stop["issues"]].count("VISIT_DURATION_CAPPED")


def _stop_of(itinerary: dict[str, Any], destination_id: int) -> dict[str, Any]:
    return next(
        stop for day in itinerary["days"] for stop in day["stops"]
        if stop["destination"]["id"] == destination_id
    )


def test_capped_visit_issue_is_recalculated_on_every_save(
    app: FastAPI, api: TestClient, token: str
) -> None:
    long_id = seed_cluster(app, 1, typical_visit_minutes=600)[0]
    short_id = seed_destination(app, "short", 10.02, 76.32, typical_visit_minutes=60)
    payload = body([long_id, short_id], pace="RELAXED",
                   default_day_start_time="06:00", default_day_end_time="22:00")
    data = generate(api, token, payload)
    stop = _stop_of(data, long_id)
    stop_id = stop["stop_id"]
    assert (stop["visit_minutes"], _capped_count(stop)) == (600, 1)
    assert _capped_count(_stop_of(data, short_id)) == 0
    day = next(d for d, plan in enumerate(data["days"]) if stop in plan["stops"])

    # A user override, even of 600 minutes, is used exactly: no cap and no issue.
    payload = schedule_body(data)
    payload["days"][day]["visit_minutes_overrides"] = {str(stop_id): 600}
    overridden = put_schedule(api, token, data["id"], payload).json()
    stop = _stop_of(overridden, long_id)
    assert (stop["visit_minutes"], stop["visit_minutes_override"], _capped_count(stop)) == (600, 600, 0)

    # Back to the planned length: the cap applies again and the issue returns once.
    payload = schedule_body(overridden)
    payload["days"][day]["visit_minutes_overrides"] = {str(stop_id): None}
    cleared = put_schedule(api, token, data["id"], payload).json()
    assert _capped_count(_stop_of(cleared, long_id)) == 1

    # Saving the same schedule again does not accumulate the issue.
    again = put_schedule(api, token, data["id"], schedule_body(cleared)).json()
    assert _capped_count(_stop_of(again, long_id)) == 1

    # Unscheduled by the user: no stop issues are kept.
    layout = [[s for s in seq if s != stop_id] for seq in _layout(again)]
    response = put_schedule(api, token, data["id"], _with_layout(again, layout, unscheduled_stop_ids=[stop_id]))
    assert response.status_code == 200, response.text
    off = response.json()
    assert [item["stop_id"] for item in off["unscheduled"]] == [stop_id]
    with db(app) as session:
        assert session.get(ItineraryStop, stop_id).issues == []

    # Moved back into a day: the cap applies and the issue is added.
    layout[day].insert(0, stop_id)
    back = put_schedule(api, token, data["id"], _with_layout(off, layout, unscheduled_stop_ids=[])).json()
    stop = _stop_of(back, long_id)
    assert (stop["stop_id"], stop["visit_minutes"], _capped_count(stop)) == (stop_id, 600, 1)
    assert _capped_count(_stop_of(back, short_id)) == 0


def test_moderate_itinerary_never_gets_the_capped_issue(
    app: FastAPI, api: TestClient, token: str
) -> None:
    ids = seed_cluster(app, 1, typical_visit_minutes=600)
    payload = body(ids, default_day_start_time="06:00", default_day_end_time="22:00")  # MODERATE
    data = generate(api, token, payload)
    edited = put_schedule(api, token, data["id"], schedule_body(data)).json()
    for itinerary in (data, edited):
        assert _capped_count(itinerary["days"][0]["stops"][0]) == 0


def test_unscheduling_and_removing_stops(app: FastAPI, api: TestClient, token: str) -> None:
    data = _generated(app, api, token, count=4)
    layout = _layout(data)
    day = max(range(len(layout)), key=lambda d: len(layout[d]))
    unscheduled, removed = layout[day][0], layout[day][1]
    new = [[s for s in seq if s not in (unscheduled, removed)] for seq in layout]
    payload = _with_layout(data, new, unscheduled_stop_ids=[unscheduled], removed_stop_ids=[removed])
    response = put_schedule(api, token, data["id"], payload)
    assert response.status_code == 200, response.text
    edited = response.json()
    assert [(item["stop_id"], item["reason"]) for item in edited["unscheduled"]] == [(unscheduled, None)]
    every_id = {stop["stop_id"] for d in edited["days"] for stop in d["stops"]} | {unscheduled}
    assert removed not in every_id
    assert edited["totals"]["scheduled_stops"] == sum(len(seq) for seq in new)
    assert _stops(app) == 3

    # Scheduling it again: the stop returns to a day and gets a leg.
    back = _with_layout(edited, [seq + ([unscheduled] if i == day else []) for i, seq in enumerate(new)],
                        unscheduled_stop_ids=[])
    again = put_schedule(api, token, data["id"], back).json()
    assert again["unscheduled"] == []
    assert again["days"][day]["stops"][-1]["stop_id"] == unscheduled
    assert again["days"][day]["stops"][-1]["leg"]["travel_duration_source"] == "ESTIMATED"


def test_planner_reason_is_kept_while_a_stop_stays_unscheduled(
    app: FastAPI, api: TestClient, token: str
) -> None:
    closed = seed_destination(
        app, "closed", 10.01, 76.31,
        hours_status=OpeningHoursStatus.VERIFIED, hours=[(3, "09:00", "17:00")],
    )
    open_id = seed_cluster(app, 1)[0]
    data = generate(api, token, body([closed, open_id]))
    assert data["unscheduled"][0]["reason"] == "CLOSED_ON_ALL_TRIP_DAYS"
    edited = put_schedule(api, token, data["id"], schedule_body(data)).json()
    assert edited["unscheduled"][0]["reason"] == "CLOSED_ON_ALL_TRIP_DAYS"


# --------------------------------------------------------------------------- every stop unscheduled


@pytest.fixture
def planner_inputs(monkeypatch: pytest.MonkeyPatch) -> list[int]:
    """Records how many stops each edit hands the Scheduler; it is never called with none."""
    sizes: list[int] = []
    original = itinerary_service.schedule

    def recording(request: Any, assignment: Any, config: Any) -> Any:
        sizes.append(len(request.stops))
        assert request.stops, "the Scheduler must never get an empty destination set"
        return original(request, assignment, config)

    monkeypatch.setattr(itinerary_service, "schedule", recording)
    return sizes


def _all_ids(itinerary: dict[str, Any]) -> list[int]:
    scheduled = [stop_id for sequence in _layout(itinerary) for stop_id in sequence]
    return sorted(scheduled + [item["stop_id"] for item in itinerary["unscheduled"]])


def _visit_minutes(app: FastAPI) -> dict[int, int | None]:
    with db(app) as session:
        return {stop.id: stop.visit_minutes for stop in session.scalars(select(ItineraryStop))}


def _assert_all_unscheduled(edited: dict[str, Any], ids: list[int], version: int) -> None:
    assert edited["version"] == version
    assert all(day["stops"] == [] for day in edited["days"])
    assert sorted(item["stop_id"] for item in edited["unscheduled"]) == ids
    assert edited["totals"]["scheduled_stops"] == 0
    assert edited["totals"]["unscheduled_stops"] == len(ids)
    assert edited["totals"]["travel_minutes"] == 0
    assert edited["totals"]["distance_meters"] == 0


def test_unscheduling_the_final_scheduled_stop(
    app: FastAPI, api: TestClient, token: str, routing: RecordingRouting, planner_inputs: list[int]
) -> None:
    data = _generated(app, api, token)
    ids = _all_ids(data)
    keep = ids[0]
    # A partly scheduled itinerary: one stop left on day 1, the rest unscheduled.
    partial = put_schedule(api, token, data["id"], _with_layout(
        data, [[keep], []], unscheduled_stop_ids=[i for i in ids if i != keep]))
    assert partial.status_code == 200, partial.text
    partial_data = partial.json()
    assert partial_data["version"] == 2
    assert _layout(partial_data) == [[keep], []]
    assert planner_inputs == [1]
    calls = len(routing.calls)
    minutes_before = _visit_minutes(app)

    # Unscheduling that last stop leaves nothing scheduled on any day.
    response = put_schedule(api, token, data["id"], _with_layout(
        partial_data, [[], []], unscheduled_stop_ids=ids))
    assert response.status_code == 200, response.text
    edited = response.json()
    _assert_all_unscheduled(edited, ids, version=3)
    assert all(item["reason"] is None for item in edited["unscheduled"])
    assert planner_inputs == [1, len(ids)]  # the remaining stops, none of them assigned
    assert len(routing.calls) == calls  # no leg is needed
    assert _stops(app) == len(ids)  # every stop record kept
    assert _visit_minutes(app) == minutes_before
    assert all(day["day_start_time"] == "09:00" for day in edited["days"])
    assert _get(api, token, data["id"]) == edited


def test_all_unscheduled_schedule_saves_again_keeps_windows_and_reads_back(
    app: FastAPI, api: TestClient, token: str, routing: RecordingRouting, planner_inputs: list[int]
) -> None:
    data = _generated(app, api, token)
    ids = _all_ids(data)
    first = put_schedule(api, token, data["id"], _with_layout(data, [[], []], unscheduled_stop_ids=ids))
    assert first.status_code == 200, first.text
    _assert_all_unscheduled(first.json(), ids, version=2)

    # Saving the already empty schedule again, with a new window for day 2.
    payload = schedule_body(first.json())
    payload["days"][1]["day_start_time"] = "10:30"
    payload["days"][1]["day_end_time"] = "16:00"
    again = put_schedule(api, token, data["id"], payload)
    assert again.status_code == 200, again.text
    edited = again.json()
    _assert_all_unscheduled(edited, ids, version=3)
    assert (edited["days"][1]["day_start_time"], edited["days"][1]["day_end_time"]) == ("10:30", "16:00")
    assert len(routing.calls) == 1  # generation only
    assert planner_inputs == [len(ids), len(ids)]
    fetched = _get(api, token, data["id"])
    assert fetched == edited
    assert _stops(app) == len(ids)


def test_stop_can_be_scheduled_again_after_an_all_unscheduled_save(
    app: FastAPI, api: TestClient, token: str, routing: RecordingRouting
) -> None:
    data = _generated(app, api, token)
    ids = _all_ids(data)
    empty = put_schedule(api, token, data["id"], _with_layout(data, [[], []], unscheduled_stop_ids=ids))
    assert empty.status_code == 200, empty.text
    chosen = ids[-1]
    calls = len(routing.calls)
    back = put_schedule(api, token, data["id"], _with_layout(
        empty.json(), [[], [chosen]], unscheduled_stop_ids=[i for i in ids if i != chosen]))
    assert back.status_code == 200, back.text
    edited = back.json()
    assert edited["version"] == 3
    assert _layout(edited) == [[], [chosen]]
    stop = edited["days"][1]["stops"][0]
    assert stop["arrival_time"] is not None and stop["leg"] is not None
    assert sorted(item["stop_id"] for item in edited["unscheduled"]) == [i for i in ids if i != chosen]
    assert edited["totals"]["scheduled_stops"] == 1
    assert len(routing.calls) == calls + 1  # the reused-leg rule still applies: missing legs are routed
    assert _get(api, token, data["id"]) == edited


def test_stale_version_on_an_all_unscheduled_save_is_409(
    app: FastAPI, api: TestClient, token: str
) -> None:
    data = _generated(app, api, token)
    ids = _all_ids(data)
    assert put_schedule(api, token, data["id"], schedule_body(data)).status_code == 200
    before = _get(api, token, data["id"])
    stale = put_schedule(api, token, data["id"], _with_layout(data, [[], []], unscheduled_stop_ids=ids))
    assert stale.status_code == 409
    assert error_code(stale) == "VERSION_CONFLICT"
    assert stale.json()["error"]["details"][0]["current_version"] == 2
    assert _get(api, token, data["id"]) == before

    # And the other way round: an empty schedule's stale version is rejected too.
    empty = put_schedule(api, token, data["id"], _with_layout(before, [[], []], unscheduled_stop_ids=ids))
    assert empty.status_code == 200, empty.text
    assert empty.json()["version"] == 3
    stale_again = put_schedule(api, token, data["id"], schedule_body(before))  # version 2
    assert stale_again.status_code == 409
    assert stale_again.json()["error"]["details"][0]["current_version"] == 3
    assert _get(api, token, data["id"]) == empty.json()


def test_planner_reason_survives_an_all_unscheduled_save(
    app: FastAPI, api: TestClient, token: str
) -> None:
    closed = seed_destination(
        app, "closed", 10.01, 76.31,
        hours_status=OpeningHoursStatus.VERIFIED, hours=[(3, "09:00", "17:00")],
    )
    open_id = seed_cluster(app, 1)[0]
    data = generate(api, token, body([closed, open_id]))
    ids = _all_ids(data)
    layout = [[] for _ in data["days"]]
    response = put_schedule(api, token, data["id"], _with_layout(data, layout, unscheduled_stop_ids=ids))
    assert response.status_code == 200, response.text
    reasons = {item["destination"]["id"]: item["reason"] for item in response.json()["unscheduled"]}
    assert reasons == {closed: "CLOSED_ON_ALL_TRIP_DAYS", open_id: None}


def test_removing_every_stop_is_still_rejected(app: FastAPI, api: TestClient, token: str) -> None:
    data = _generated(app, api, token)
    ids = _all_ids(data)
    response = put_schedule(api, token, data["id"], _with_layout(
        data, [[], []], unscheduled_stop_ids=[], removed_stop_ids=ids))
    assert response.status_code == 422
    assert "NO_STOPS_REMAIN" in detail_codes(response)
    assert _get(api, token, data["id"])["version"] == 1


# --------------------------------------------------------------------------- optimistic locking (AC-027)


def test_stale_version_is_409_and_changes_nothing(app: FastAPI, api: TestClient, token: str) -> None:
    data = _generated(app, api, token)
    assert put_schedule(api, token, data["id"], schedule_body(data)).status_code == 200
    before = _get(api, token, data["id"])
    layout = _layout(data)
    reversed_layout = [list(reversed(seq)) for seq in layout]
    stale = put_schedule(api, token, data["id"], _with_layout(data, reversed_layout))  # version 1
    assert stale.status_code == 409
    assert error_code(stale) == "VERSION_CONFLICT"
    assert stale.json()["error"]["details"][0]["current_version"] == 2
    assert _get(api, token, data["id"]) == before


def test_concurrent_change_after_reading_is_409(
    app: FastAPI, api: TestClient, token: str, monkeypatch: pytest.MonkeyPatch
) -> None:
    """Another writer bumps the version between this request's read and its write."""
    data = _generated(app, api, token)
    original = itinerary_service._validate_schedule

    def racing(itinerary: Any, body_: Any) -> Any:
        with db(app) as other:
            row = other.get(Itinerary, data["id"])
            assert row is not None
            row.version += 1
            other.commit()
        return original(itinerary, body_)

    monkeypatch.setattr(itinerary_service, "_validate_schedule", racing)
    before_stops = _get(api, token, data["id"])["days"]
    response = put_schedule(api, token, data["id"], schedule_body(data))
    assert response.status_code == 409
    assert response.json()["error"]["details"][0]["current_version"] == 2
    monkeypatch.setattr(itinerary_service, "_validate_schedule", original)
    after = _get(api, token, data["id"])
    assert after["version"] == 2 and after["days"] == before_stops


# --------------------------------------------------------------------------- validation


def _invalid(app: FastAPI, api: TestClient, token: str, mutate: Any) -> Any:
    data = _generated(app, api, token)
    payload = schedule_body(data)
    mutate(payload, data)
    response = put_schedule(api, token, data["id"], payload)
    after = _get(api, token, data["id"])
    assert after["version"] == 1 and after["days"] == data["days"], "nothing may change"
    return response


def _first_stop(data: dict[str, Any]) -> tuple[int, int]:
    for index, day in enumerate(data["days"]):
        if day["stops"]:
            return index, day["stops"][0]["stop_id"]
    raise AssertionError("no scheduled stop")


CASES = {
    "missing day": (lambda p, d: p["days"].pop(), "DAY_SET_MISMATCH"),
    "duplicate day": (lambda p, d: p["days"].append(copy.deepcopy(p["days"][0])), "DAY_SET_MISMATCH"),
    "unknown day": (lambda p, d: p["days"][1].update(day_number=3), "DAY_SET_MISMATCH"),
    "missing stop": (lambda p, d: p["days"][_first_stop(d)[0]]["stop_ids"].pop(0), "STOP_SET_MISMATCH"),
    "stop twice": (lambda p, d: p["unscheduled_stop_ids"].append(_first_stop(d)[1]), "STOP_SET_MISMATCH"),
    "unknown stop": (lambda p, d: p["removed_stop_ids"].append(999_999), "UNKNOWN_STOP"),
    "short window": (lambda p, d: p["days"][0].update(day_end_time="10:00"), "INVALID_TIME_WINDOW"),
    "reversed window": (lambda p, d: p["days"][0].update(day_start_time="19:00"), "INVALID_TIME_WINDOW"),
    "override too short": (
        lambda p, d: p["days"][_first_stop(d)[0]].update(visit_minutes_overrides={str(_first_stop(d)[1]): 9}),
        "INVALID_OVERRIDE",
    ),
    "override too long": (
        lambda p, d: p["days"][_first_stop(d)[0]].update(visit_minutes_overrides={str(_first_stop(d)[1]): 601}),
        "INVALID_OVERRIDE",
    ),
    "override for another day": (
        lambda p, d: p["days"][1 - _first_stop(d)[0]].update(visit_minutes_overrides={str(_first_stop(d)[1]): 60}),
        "INVALID_OVERRIDE",
    ),
    "override key not an id": (
        lambda p, d: p["days"][0].update(visit_minutes_overrides={"abc": 60}),
        "INVALID_OVERRIDE",
    ),
    "everything removed": (
        lambda p, d: (
            p.update(
                removed_stop_ids=[s for day in p["days"] for s in day["stop_ids"]] + p["unscheduled_stop_ids"],
                unscheduled_stop_ids=[],
            ),
            [day.update(stop_ids=[]) for day in p["days"]],
        ),
        "NO_STOPS_REMAIN",
    ),
}


@pytest.mark.parametrize("case", sorted(CASES))
def test_schedule_validation_codes(app: FastAPI, api: TestClient, token: str, case: str) -> None:
    mutate, code = CASES[case]
    response = _invalid(app, api, token, mutate)
    assert response.status_code == 422, response.text
    assert error_code(response) == "VALIDATION_ERROR"
    assert code in detail_codes(response)


def test_another_itinerarys_stop_is_unknown(app: FastAPI, api: TestClient, token: str) -> None:
    first = _generated(app, api, token)
    other_ids = [stop["destination"]["id"] for day in first["days"] for stop in day["stops"]]
    second = generate(api, token, body(other_ids[:1], title="Second"))
    foreign = _first_stop(first)[1]
    payload = schedule_body(second)
    payload["removed_stop_ids"] = [foreign]
    response = put_schedule(api, token, second["id"], payload)
    assert response.status_code == 422
    assert detail_codes(response) == ["UNKNOWN_STOP"]


@pytest.mark.parametrize(
    "mutate",
    [
        lambda p: p.update(version=0),
        lambda p: p.pop("version"),
        lambda p: p.update(extra=True),
        lambda p: p["days"][0].update(visit_minutes_overrides={"1": "60"}),
        lambda p: p["days"][0].update(visit_minutes_overrides={"1": 60.5}),
        lambda p: p["days"][0].update(day_start_time="9:00"),
        lambda p: p["days"][0].update(stop_ids=[0]),
    ],
)
def test_schedule_schema_errors(app: FastAPI, api: TestClient, token: str, mutate: Any) -> None:
    data = _generated(app, api, token)
    payload = schedule_body(data)
    mutate(payload)
    response = put_schedule(api, token, data["id"], payload)
    assert response.status_code == 422
    assert error_code(response) == "VALIDATION_ERROR"


def test_order_running_past_midnight_is_rejected(app: FastAPI, api: TestClient, token: str) -> None:
    """Stored times are wall-clock times within one day; such an order cannot be saved."""
    data = _generated(app, api, token)
    payload = schedule_body(data)
    layout = _layout(data)
    day = max(range(len(layout)), key=lambda d: len(layout[d]))
    payload["days"][day].update(
        day_start_time="13:00",
        day_end_time="23:00",
        visit_minutes_overrides={str(stop_id): 600 for stop_id in layout[day]},
    )
    before = _get(api, token, data["id"])
    response = put_schedule(api, token, data["id"], payload)
    assert response.status_code == 422
    assert detail_codes(response) == ["DAY_PAST_MIDNIGHT"]
    assert _get(api, token, data["id"]) == before


# --------------------------------------------------------------------------- "today" rule on edits


def test_edit_on_a_day_that_has_ended_reports_a_violation(
    app: FastAPI, api: TestClient, token: str
) -> None:
    ids = seed_cluster(app, 2)
    today = datetime(2027, 1, 10, 9, 0, tzinfo=IST)
    fix_clock(app, today)
    payload = body(
        ids,
        start_date=today.date().isoformat(),
        end_date=(today.date() + timedelta(days=1)).isoformat(),
    )
    data = generate(api, token, payload)
    assert data["days"][0]["stops"], "planned in the morning"
    fix_clock(app, today.replace(hour=17, minute=30))
    response = put_schedule(api, token, data["id"], schedule_body(data))
    assert response.status_code == 200
    edited = response.json()
    first = edited["days"][0]
    assert "DAY_ALREADY_ENDED" in [issue["code"] for issue in first["issues"]]
    assert "DAY_WINDOW_EXCEEDED" in [issue["code"] for issue in first["issues"]]
    assert edited["feasibility_status"] == "INFEASIBLE"
