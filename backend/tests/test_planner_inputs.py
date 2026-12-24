"""Pre-processing (ITINERARY_ENGINE §5.1, §5.2) and request validation."""

from __future__ import annotations

import dataclasses

import pytest

from app.planner import (
    DEFAULT_CONFIG,
    DayWindow,
    HoursStatus,
    InvalidPlanRequest,
    LegSource,
    MatrixCell,
    Pace,
    PlanRequest,
    RawLeg,
    TripStyle,
    build_matrix,
    buffered_travel_minutes,
    plan,
    visit_minutes,
)
from tests.planner_support import days, hours, stop, uniform_matrix

# --------------------------------------------------------------------------- §5.1


@pytest.mark.parametrize(
    ("base", "pace", "expected"),
    [
        (60, Pace.MODERATE, 60),
        (60, Pace.PACKED, 50),  # 51 → 50
        (60, Pace.RELAXED, 75),
        (90, Pace.RELAXED, 115),  # 112.5 → 115 (half up)
        (45, Pace.PACKED, 40),  # 38.25 → 40
        (2, Pace.PACKED, 5),  # never below 5 minutes
    ],
)
def test_visit_minutes_round_to_five(base: int, pace: Pace, expected: int) -> None:
    assert visit_minutes(base, pace) == expected


def test_visit_override_replaces_the_result_exactly() -> None:
    assert visit_minutes(60, Pace.RELAXED, override_min=37) == 37


@pytest.mark.parametrize(("base", "override"), [(0, None), (60, 0), ("60", None), (60, 1.5)])
def test_visit_minutes_rejects_bad_values(base, override) -> None:
    with pytest.raises(ValueError):
        visit_minutes(base, Pace.MODERATE, override_min=override)


# --------------------------------------------------------------------------- §5.2


@pytest.mark.parametrize(
    ("drive", "pace", "expected"),
    [
        (5, Pace.MODERATE, 21),  # ceil(5.75) + 15: the documented example
        (180, Pace.MODERATE, 222),  # 207 + 15
        (0, Pace.PACKED, 10),
        (100, Pace.RELAXED, 135),  # 115 + 20
        (1, Pace.MODERATE, 17),  # ceil(1.15) = 2
    ],
)
def test_buffered_travel_minutes(drive: int, pace: Pace, expected: int) -> None:
    assert buffered_travel_minutes(drive, pace) == expected


def test_buffer_comes_from_the_configuration() -> None:
    config = dataclasses.replace(DEFAULT_CONFIG, buffer_factor_percent=100, transition_min_moderate=0)
    assert buffered_travel_minutes(37, Pace.MODERATE, config) == 37


def test_buffered_travel_rejects_negative_drive_time() -> None:
    with pytest.raises(ValueError):
        buffered_travel_minutes(-1, Pace.MODERATE)


def test_build_matrix_buffers_travel_and_keeps_raw_values_and_sources() -> None:
    raw = [
        [RawLeg(0, 0, True, LegSource.ESTIMATED), RawLeg(20, 15_000, True, LegSource.ESTIMATED)],
        [RawLeg(None, None, False, LegSource.OSRM), RawLeg(9, 9, True, LegSource.OSRM)],
    ]
    matrix = build_matrix(raw, Pace.MODERATE)
    assert matrix[0][1] == MatrixCell(38, 20, 15_000, True, LegSource.ESTIMATED)  # ceil(23) + 15
    assert matrix[1][0] == MatrixCell(None, None, None, False, LegSource.OSRM)
    assert matrix[1][1] == MatrixCell(0, 0, 0, True, LegSource.OSRM)  # diagonal ignored


def test_build_matrix_rejects_malformed_input() -> None:
    with pytest.raises(ValueError, match="square"):
        build_matrix([[RawLeg(0, 0, True, LegSource.OSRM)], []], Pace.MODERATE)
    with pytest.raises(ValueError, match="drive minutes"):
        build_matrix(
            [[RawLeg(0, 0, True, LegSource.OSRM), RawLeg(None, 5, True, LegSource.OSRM)]] * 2, Pace.MODERATE
        )


# --------------------------------------------------------------------------- validation


def valid(**changes) -> PlanRequest:
    base = PlanRequest(
        days=days(2),
        stops=(stop("a", 1), stop("b", 2, status=HoursStatus.VERIFIED, weekly=hours((540, 1000)))),
        matrix=uniform_matrix(3),
        trip_style=TripStyle.TOURING,
    )
    return dataclasses.replace(base, **changes)


def test_valid_request_plans() -> None:
    assert plan(valid()).unscheduled == ()


@pytest.mark.parametrize(
    ("changes", "message"),
    [
        ({"trip_style": "ROAD_TRIP"}, "trip_style"),
        ({"days": ()}, "1–14 days"),
        ({"days": days(15)}, "1–14 days"),
        ({"days": (DayWindow(2, 1, 480, 1080),)}, "Day numbers"),
        ({"days": (DayWindow(1, 0, 480, 1080),)}, "weekday"),
        ({"days": (DayWindow(1, 1, 480, 1080), DayWindow(2, 3, 480, 1080))}, "consecutive"),
        ({"days": (DayWindow(1, 1, 1080, 480),)}, "time window"),
        ({"days": (DayWindow(1, 1, 480, 1500),)}, "time window"),
        ({"today_now_min": 1440}, "today_now_min"),
        ({"today_now_min": True}, "today_now_min"),
        ({"stops": (), "matrix": uniform_matrix(1)}, "1–20 destinations"),
        ({"stops": tuple(stop(f"s{k}", k) for k in range(1, 22)), "matrix": uniform_matrix(22)}, "1–20"),
        ({"stops": (stop("a", 1), stop("a", 2))}, "duplicate stop_key"),
        ({"stops": (stop("", 1), stop("b", 2))}, "non-empty stop_key"),
        ({"stops": (stop("a", 1), stop("b", 1))}, "duplicate destination_id"),
        ({"stops": (stop("a", 0), stop("b", 2))}, "positive integer"),
        ({"stops": (stop("a", 1, priority="URGENT"), stop("b", 2))}, "priority"),
        ({"stops": (stop("a", 1, status="SOMETIMES"), stop("b", 2))}, "hours_status"),
        ({"stops": (stop("a", 1, visit=0), stop("b", 2))}, "visit_min"),
        ({"stops": (stop("a", 1, visit=30.0), stop("b", 2))}, "visit_min"),
        ({"stops": (dataclasses.replace(stop("a", 1), duration_defaulted=1), stop("b", 2))}, "boolean"),
        ({"stops": (stop("a", 1, weekly=((),) * 6), stop("b", 2))}, "7 weekdays"),
        ({"stops": (stop("a", 1, status=HoursStatus.VERIFIED, weekly=([],) * 7), stop("b", 2))}, "tuples"),
        (
            {"stops": (stop("a", 1, status=HoursStatus.VERIFIED, weekly=hours((600, 500))), stop("b", 2))},
            "sorted and disjoint",
        ),
        (
            {"stops": (stop("a", 1, status=HoursStatus.VERIFIED, weekly=hours((600, 700), (650, 800))), stop("b", 2))},
            "sorted and disjoint",
        ),
        (
            {"stops": (stop("a", 1, status=HoursStatus.VERIFIED, weekly=hours((600,))), stop("b", 2))},
            "an interval",
        ),
        ({"stops": (stop("a", 1, weekly=hours((600, 700))), stop("b", 2))}, "no opening intervals"),
        ({"matrix": uniform_matrix(2)}, "3 × 3"),
        (
            {"matrix": tuple(tuple(c if (i, j) != (0, 1) else MatrixCell(-1, 1, 1, True, LegSource.OSRM) for j, c in enumerate(r)) for i, r in enumerate(uniform_matrix(3)))},
            "non-negative",
        ),
        (
            {"matrix": tuple(tuple(c if (i, j) != (0, 1) else MatrixCell(5, None, None, False, LegSource.OSRM) for j, c in enumerate(r)) for i, r in enumerate(uniform_matrix(3)))},
            "no travel time",
        ),
        (
            {"matrix": tuple(tuple(c if (i, j) != (0, 1) else MatrixCell(5, 5, 5, True, "GOOGLE") for j, c in enumerate(r)) for i, r in enumerate(uniform_matrix(3)))},
            "source",
        ),
    ],
)
def test_invalid_requests_are_refused(changes: dict, message: str) -> None:
    with pytest.raises(InvalidPlanRequest, match=message):
        plan(valid(**changes))


def test_touching_intervals_are_allowed() -> None:
    touching = stop("a", 1, status=HoursStatus.VERIFIED, weekly=hours((540, 600), (600, 900)))
    request = valid(stops=(touching, stop("b", 2)))
    assert plan(request).unscheduled == ()
