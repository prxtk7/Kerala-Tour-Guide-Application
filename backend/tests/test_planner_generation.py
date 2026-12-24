"""Generation behaviour: pre-check reasons, priorities, "today" rule (ITINERARY_ENGINE §4.3, §5.4).

Planner-level acceptance: AC-023 and AC-024 (and the planner part of AC-022). Synthetic data only.
"""

from __future__ import annotations

from app.planner import (
    DEFAULT_CONFIG,
    DayWindow,
    FeasibilityStatus,
    HoursStatus,
    LegSource,
    PlanRequest,
    Priority,
    TripStyle,
    UnscheduledReason,
    plan,
    result_to_json,
)
from tests.planner_support import days, hours, stop, uniform_matrix

BASE = TripStyle.BASE_CAMP
TOURING = TripStyle.TOURING


def request(stops, *, style=BASE, trip_days=None, travel=30, overrides=None, today=None, source=LegSource.OSRM):
    return PlanRequest(
        days=trip_days or days(1),
        stops=tuple(stops),
        matrix=uniform_matrix(len(stops) + 1, travel, source, overrides),
        trip_style=style,
        today_now_min=today,
    )


def placed(result):
    return [[s.stop_key for s in day.stops] for day in result.days]


def reasons(result):
    return {u.stop_key: u.reason for u in result.unscheduled}


def test_ac023_verified_closed_on_every_trip_weekday():
    """AC-023: verified closed on every trip weekday → CLOSED_ON_ALL_TRIP_DAYS."""
    # Trip Monday–Tuesday; open only at weekends.
    weekend_only = stop("closed", 1, status=HoursStatus.VERIFIED, weekly=hours((540, 1020), weekdays=[6, 7]))
    open_one = stop("open", 2)
    result = plan(request([weekend_only, open_one], trip_days=days(2)))
    assert reasons(result) == {"closed": UnscheduledReason.CLOSED_ON_ALL_TRIP_DAYS}
    assert placed(result) == [["open"], []]


def test_ac024_high_priority_wins_when_only_one_of_two_identical_stops_fits():
    """AC-024: where only one of two otherwise identical destinations fits, HIGH is scheduled."""
    for high_key, normal_key in (("a", "b"), ("b", "a")):
        stops = sorted(
            [
                stop(high_key, 1 if high_key == "a" else 2, visit=300, priority=Priority.HIGH),
                stop(normal_key, 1 if normal_key == "a" else 2, visit=300, priority=Priority.NORMAL),
            ],
            key=lambda s: s.stop_key,
        )
        # 08:00–16:00 holds one 5-hour visit plus travel, not two.
        result = plan(request(stops, trip_days=days(1, 480, 960)))
        assert placed(result) == [[high_key]]
        assert reasons(result) == {normal_key: UnscheduledReason.INSUFFICIENT_TIME}
        assert result.metrics.scheduled_high == 1 and result.metrics.scheduled_normal == 0


def test_visit_longer_than_opening():
    short_hours = stop("a", 1, visit=120, status=HoursStatus.VERIFIED, weekly=hours((600, 660)))
    assert reasons(plan(request([short_hours]))) == {"a": UnscheduledReason.VISIT_LONGER_THAN_OPENING}


def test_opening_outside_every_day_window_counts_as_too_short():
    night_only = stop("a", 1, visit=60, status=HoursStatus.VERIFIED, weekly=hours((1200, 1400)))
    result = plan(request([night_only], trip_days=days(1, 480, 1080)))
    assert reasons(result) == {"a": UnscheduledReason.VISIT_LONGER_THAN_OPENING}


def test_visit_longer_than_day():
    assert reasons(plan(request([stop("a", 1, visit=700)], trip_days=days(1, 480, 1080)))) == {
        "a": UnscheduledReason.VISIT_LONGER_THAN_DAY
    }


def test_unreachable_destination():
    req = request([stop("a", 1), stop("b", 2)], overrides={(0, 2): None, (1, 2): None})
    result = plan(req)
    assert reasons(result) == {"b": UnscheduledReason.UNREACHABLE}
    assert placed(result) == [["a"]]


def test_missing_leg_is_avoided_through_another_predecessor():
    # No route start → b, but a → b exists: b is reached via a (H-7, ITINERARY_ENGINE §9).
    req = request([stop("a", 1), stop("b", 2)], style=TOURING, overrides={(0, 2): None})
    result = plan(req)
    assert placed(result) == [["a", "b"]]
    assert result.unscheduled == ()


def test_too_far_for_a_base_camp_day():
    far = stop("far", 1, visit=60)
    req = request([far], trip_days=days(1, 480, 1080), overrides={(0, 1): 300, (1, 0): 300})
    assert reasons(plan(req)) == {"far": UnscheduledReason.TOO_FAR_FOR_DAY}


def test_touring_is_not_pre_checked_for_distance():
    far = stop("far", 1, visit=60)
    req = request([far], style=TOURING, trip_days=days(1, 480, 1080), overrides={(0, 1): 300, (1, 0): 300})
    result = plan(req)
    assert placed(result) == [["far"]]  # one-way 300 + 60 fits a TOURING day


def test_insufficient_time_when_capacity_runs_out():
    stops = [stop(f"s{k}", k, visit=240) for k in range(1, 4)]
    result = plan(request(stops, trip_days=days(1, 480, 1080)))
    assert result.metrics.scheduled_normal == 2
    assert list(reasons(result).values()) == [UnscheduledReason.INSUFFICIENT_TIME]


def test_every_stop_unscheduled_when_nothing_fits():
    stops = [stop("a", 1, visit=700), stop("b", 2, status=HoursStatus.VERIFIED, weekly=hours((480, 1000), weekdays=[5]))]
    result = plan(request(stops, trip_days=days(1, 480, 1080)))
    assert placed(result) == [[]]
    assert reasons(result) == {
        "a": UnscheduledReason.VISIT_LONGER_THAN_DAY,
        "b": UnscheduledReason.CLOSED_ON_ALL_TRIP_DAYS,
    }


def test_trip_starting_today_schedules_nothing_before_now():
    """AC-022 (planner part): generating at 15:10 IST schedules no day-1 visit before 15:10."""
    stops = [stop(f"s{k}", k, visit=45) for k in range(1, 5)]
    result = plan(request(stops, trip_days=days(1, 480, 1200), today=910))
    day1 = result.days[0]
    assert len(day1.stops) == 3  # 15:10–20:00 holds three 45-minute visits with legs
    assert all(s.arrival_min >= 910 and s.visit_start_min >= 910 for s in day1.stops)
    assert day1.departure_min >= 910


def test_day_one_already_ended_takes_no_stops():
    stops = [stop("a", 1, visit=60)]
    result = plan(request(stops, trip_days=days(2, 480, 1080), today=1050))
    assert placed(result) == [[], ["a"]]
    assert "DAY_ALREADY_ENDED" in [str(code) for code in result.days[0].issues]


def test_one_day_trip_that_already_ended_leaves_everything_unscheduled():
    result = plan(request([stop("a", 1)], trip_days=days(1, 480, 1080), today=1075))
    assert reasons(result) == {"a": UnscheduledReason.INSUFFICIENT_TIME}


def test_split_verified_hours_are_respected_by_generation():
    split = stop("a", 1, visit=90, status=HoursStatus.VERIFIED, weekly=hours((540, 600), (720, 900)))
    result = plan(request([split]))
    visit = result.days[0].stops[0]
    assert 720 <= visit.visit_start_min and visit.departure_min <= 900


def test_prefers_listed_unverified_hours_over_outside_placement():
    unverified = stop("u", 1, visit=60, status=HoursStatus.UNVERIFIED, weekly=hours((840, 960)))
    other = stop("o", 2, visit=60)
    result = plan(request([unverified, other], trip_days=days(2)))
    assert result.metrics.outside_listed_hours == 0
    visit = next(s for day in result.days for s in day.stops if s.stop_key == "u")
    assert 840 <= visit.visit_start_min <= 900


def test_result_reports_estimated_legs_and_never_claims_optimality():
    result = plan(request([stop("a", 1)], source=LegSource.ESTIMATED))
    assert result.metrics.estimated_legs == 2
    assert result.feasibility_status is FeasibilityStatus.FEASIBLE_WITH_WARNINGS
    assert "optimal" not in result_to_json(result).lower()  # NFR-022
    assert result.algorithm_version == DEFAULT_CONFIG.algorithm_version


def test_touring_plan_uses_each_day_window():
    stops = [stop(f"s{k}", k, visit=240) for k in range(1, 5)]
    trip = (DayWindow(1, 1, 480, 1080), DayWindow(2, 2, 600, 1080))
    result = plan(request(stops, style=TOURING, trip_days=trip))
    for day, window in zip(result.days, trip, strict=True):
        if day.stops:
            assert day.departure_min >= window.start_min and day.finish_min <= window.end_min
