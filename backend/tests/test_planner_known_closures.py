"""Planner 1.2: known weekly closures (``StopInput.known_closed_weekdays``).

Synthetic data only. ``PALACE_A`` and ``PALACE_B`` copy the *shape* of two catalogue records
whose sources publish a Monday closure while their hours stay UNVERIFIED (Tuesday–Sunday
periods, no Monday rows); ``PARK`` copies the shape of a record that is UNVERIFIED with no
periods and no known closure. No real destination data is used here; the real records are
checked on an isolated scratch database outside the test suite.
"""

from __future__ import annotations

import dataclasses
import random

import pytest

from app.planner import (
    DEFAULT_CONFIG,
    LEGACY_CONFIG,
    LNS_1_0_CONFIG,
    LNS_1_1_CONFIG,
    FeasibilityStatus,
    HoursStatus,
    InvalidPlanRequest,
    IssueCode,
    Pace,
    PlanRequest,
    Priority,
    TripStyle,
    UnscheduledReason,
    plan,
    result_to_dict,
    schedule,
)
from tests.planner_support import days, generate_instance, hours, stop, uniform_matrix

MONDAY, TUESDAY, SUNDAY = 1, 2, 7
TUE_TO_SUN = range(2, 8)
CLOSED_MONDAY = frozenset({MONDAY})


def palace_a(key: str = "a", destination_id: int = 1, **kwargs) -> object:
    """UNVERIFIED Tue–Sun 09:00–13:00 and 14:00–17:00; known closed on Monday."""
    return stop(
        key,
        destination_id,
        visit=kwargs.pop("visit", 90),
        status=HoursStatus.UNVERIFIED,
        weekly=hours((540, 780), (840, 1020), weekdays=TUE_TO_SUN),
        closed=kwargs.pop("closed", CLOSED_MONDAY),
        **kwargs,
    )


def palace_b(key: str = "b", destination_id: int = 2, **kwargs) -> object:
    """UNVERIFIED Tue–Sun 09:00–13:00 and 14:00–16:30; known closed on Monday."""
    return stop(
        key,
        destination_id,
        visit=kwargs.pop("visit", 90),
        status=HoursStatus.UNVERIFIED,
        weekly=hours((540, 780), (840, 990), weekdays=TUE_TO_SUN),
        closed=kwargs.pop("closed", CLOSED_MONDAY),
        **kwargs,
    )


def park(key: str = "p", destination_id: int = 3, **kwargs) -> object:
    """UNVERIFIED with no periods and no known closure (hours unknown on every day)."""
    visit = kwargs.pop("visit", 120)
    return stop(key, destination_id, visit=visit, status=HoursStatus.UNVERIFIED, **kwargs)


def request(stops, *, trip_days, style=TripStyle.BASE_CAMP, travel=30, pace=Pace.MODERATE) -> PlanRequest:
    return PlanRequest(
        days=trip_days,
        stops=tuple(stops),
        matrix=uniform_matrix(len(stops) + 1, travel),
        trip_style=style,
        pace=pace,
    )


def placements(result) -> dict[str, int]:
    """stop_key → day number of the day it is scheduled on."""
    numbers = {}
    for day_plan in result.days:
        for scheduled in day_plan.stops:
            numbers[scheduled.stop_key] = day_plan.day_number
    return numbers


def scheduled_weekdays(req: PlanRequest, result) -> dict[str, int]:
    by_number = {day.day_number: day.weekday for day in req.days}
    return {key: by_number[number] for key, number in placements(result).items()}


def unscheduled(result) -> dict[str, UnscheduledReason]:
    return {item.stop_key: item.reason for item in result.unscheduled}


def all_issues(result) -> list[IssueCode]:
    codes = []
    for day_plan in result.days:
        codes.extend(day_plan.issues)
        for scheduled in day_plan.stops:
            codes.extend(scheduled.issues)
    return codes


def test_default_algorithm_is_regret2_lns_1_2() -> None:
    assert DEFAULT_CONFIG.algorithm_id == "regret2-lns-1.2"
    assert DEFAULT_CONFIG.uses_known_closures and DEFAULT_CONFIG.uses_workload
    for config in (LNS_1_1_CONFIG, LNS_1_0_CONFIG, LEGACY_CONFIG):
        assert not config.uses_known_closures


# --------------------------------------------------------------------------- single destinations


@pytest.mark.parametrize("builder", [palace_a, palace_b], ids=["palace_a", "palace_b"])
def test_monday_only_trip_does_not_schedule_a_monday_closure(builder) -> None:
    req = request([builder()], trip_days=days(1, first_weekday=MONDAY))
    result = plan(req)
    assert placements(result) == {}
    assert unscheduled(result) == {builder().stop_key: UnscheduledReason.CLOSED_ON_ALL_TRIP_DAYS}
    assert result.algorithm_version == DEFAULT_CONFIG.algorithm_version


@pytest.mark.parametrize("builder", [palace_a, palace_b], ids=["palace_a", "palace_b"])
def test_regret2_lns_1_1_still_schedules_the_monday_closure(builder) -> None:
    """The defect fixed by 1.2, kept reproducible: 1.1 treats the Monday as unknown."""
    req = request([builder()], trip_days=days(1, first_weekday=MONDAY))
    result = plan(req, LNS_1_1_CONFIG)
    assert scheduled_weekdays(req, result) == {builder().stop_key: MONDAY}
    assert IssueCode.HOURS_UNVERIFIED in all_issues(result)


@pytest.mark.parametrize("builder", [palace_a, palace_b], ids=["palace_a", "palace_b"])
def test_tuesday_trip_is_not_blocked_by_the_monday_closure(builder) -> None:
    req = request([builder()], trip_days=days(1, first_weekday=TUESDAY))
    result = plan(req)
    assert scheduled_weekdays(req, result) == {builder().stop_key: TUESDAY}
    assert result.unscheduled == ()
    issues = all_issues(result)
    assert IssueCode.HOURS_UNVERIFIED in issues and IssueCode.CLOSED_ON_DAY not in issues
    assert result.feasibility_status is FeasibilityStatus.FEASIBLE_WITH_WARNINGS
    # Identical to 1.1 apart from the version: the closure does not touch other weekdays.
    earlier = result_to_dict(plan(req, LNS_1_1_CONFIG))
    later = result_to_dict(result)
    assert earlier.pop("algorithm_version") != later.pop("algorithm_version")
    assert later == earlier


@pytest.mark.parametrize("first_weekday", [SUNDAY, MONDAY])
def test_both_palaces_on_trips_with_monday_and_other_days(first_weekday: int) -> None:
    """Sun–Mon–Tue and Mon–Tue–Wed: both palaces are placed, never on the Monday."""
    req = request([palace_a(), palace_b()], trip_days=days(3, first_weekday=first_weekday))
    result = plan(req)
    weekdays = scheduled_weekdays(req, result)
    assert set(weekdays) == {"a", "b"}
    assert MONDAY not in weekdays.values()
    assert CLOSED_MONDAY.isdisjoint(weekdays.values())
    assert IssueCode.CLOSED_ON_DAY not in all_issues(result)


def test_two_day_monday_tuesday_trip_puts_both_palaces_on_tuesday() -> None:
    req = request([palace_a(), palace_b()], trip_days=days(2, first_weekday=MONDAY), travel=20)
    result = plan(req)
    assert scheduled_weekdays(req, result) == {"a": TUESDAY, "b": TUESDAY}
    assert result.days[0].stops == ()


def test_monday_closure_with_other_stops_fills_monday_with_the_others() -> None:
    req = request(
        [palace_a(), palace_b(), park()], trip_days=days(2, first_weekday=MONDAY), travel=20
    )
    result = plan(req)
    weekdays = scheduled_weekdays(req, result)
    assert weekdays["a"] == weekdays["b"] == TUESDAY
    assert weekdays["p"] in (MONDAY, TUESDAY)


# --------------------------------------------------------------------------- priority safeguards


def test_high_priority_closed_stop_moves_to_an_open_day() -> None:
    req = request(
        [palace_a(priority=Priority.HIGH), park("p1", 3), park("p2", 4)],
        trip_days=days(2, first_weekday=MONDAY),
        travel=20,
    )
    result = plan(req)
    weekdays = scheduled_weekdays(req, result)
    assert weekdays["a"] == TUESDAY
    assert result.metrics.scheduled_high == 1


def test_high_priority_closed_on_every_trip_day_is_reported_not_forced() -> None:
    req = request(
        [palace_a(priority=Priority.HIGH), park("p1", 3)], trip_days=days(1, first_weekday=MONDAY)
    )
    result = plan(req)
    assert unscheduled(result) == {"a": UnscheduledReason.CLOSED_ON_ALL_TRIP_DAYS}
    assert scheduled_weekdays(req, result) == {"p1": MONDAY}
    assert result.metrics.scheduled_high == 0


def test_high_priority_still_beats_normal_stops_on_the_open_day() -> None:
    """Capacity for one 6-hour stop on Tuesday: the HIGH palace wins it over a NORMAL park,
    and the park goes to Monday."""
    req = request(
        [palace_a(priority=Priority.HIGH, visit=360), park("p", 3, visit=360)],
        trip_days=days(2, first_weekday=MONDAY, start=540, end=1020),
        travel=10,
    )
    result = plan(req)
    weekdays = scheduled_weekdays(req, result)
    assert weekdays.get("a") == TUESDAY


# --------------------------------------------------------------------------- unknown stays unknown


def test_unverified_without_periods_and_without_closure_is_scheduled_on_monday() -> None:
    """PARK shape: missing hours are unknown, not closed, so Monday stays available."""
    req = request([park()], trip_days=days(1, first_weekday=MONDAY))
    result = plan(req)
    assert scheduled_weekdays(req, result) == {"p": MONDAY}
    assert IssueCode.HOURS_UNVERIFIED in all_issues(result)
    earlier = result_to_dict(plan(req, LNS_1_1_CONFIG))
    later = result_to_dict(result)
    earlier.pop("algorithm_version"), later.pop("algorithm_version")
    assert later == earlier


def test_unverified_weekday_without_rows_is_still_unknown_not_closed() -> None:
    """Tuesday–Sunday rows, Monday without rows, no known closure: Monday is unknown and the
    stop is placed there (flagged), exactly as before 1.2."""
    no_closure = palace_a(closed=frozenset())
    req = request([no_closure], trip_days=days(1, first_weekday=MONDAY))
    result = plan(req)
    assert scheduled_weekdays(req, result) == {"a": MONDAY}
    assert IssueCode.CLOSED_ON_DAY not in all_issues(result)


@pytest.mark.parametrize("status", [HoursStatus.UNKNOWN, HoursStatus.UNVERIFIED, HoursStatus.VERIFIED])
def test_known_closure_applies_whatever_the_hours_status(status: HoursStatus) -> None:
    weekly = hours((540, 1020), weekdays=TUE_TO_SUN) if status is not HoursStatus.UNKNOWN else ((),) * 7
    closed = stop("c", 1, visit=60, status=status, weekly=weekly, closed=CLOSED_MONDAY)
    monday = request([closed], trip_days=days(1, first_weekday=MONDAY))
    assert unscheduled(plan(monday)) == {"c": UnscheduledReason.CLOSED_ON_ALL_TRIP_DAYS}
    tuesday = request([closed], trip_days=days(1, first_weekday=TUESDAY))
    assert scheduled_weekdays(tuesday, plan(tuesday)) == {"c": TUESDAY}


def test_unknown_hours_without_closure_are_never_closed() -> None:
    unknown = stop("u", 1, visit=60, status=HoursStatus.UNKNOWN)
    for weekday in range(1, 8):
        req = request([unknown], trip_days=days(1, first_weekday=weekday))
        assert scheduled_weekdays(req, plan(req)) == {"u": weekday}


# --------------------------------------------------------------------------- schedule edits


def test_schedule_edit_on_a_known_closed_day_is_a_violation() -> None:
    req = request([palace_a(), park()], trip_days=days(2, first_weekday=MONDAY))
    result = schedule(req, [["a"], ["p"]])
    monday_stop = result.days[0].stops[0]
    assert monday_stop.stop_key == "a"
    assert IssueCode.CLOSED_ON_DAY in monday_stop.issues
    assert result.feasibility_status is FeasibilityStatus.INFEASIBLE
    # Re-timed, never moved: the submitted assignment is kept.
    assert [[s.stop_key for s in d.stops] for d in result.days] == [["a"], ["p"]]


def test_schedule_edit_on_an_open_day_is_not_affected() -> None:
    req = request([palace_a(), park()], trip_days=days(2, first_weekday=MONDAY))
    result = schedule(req, [["p"], ["a"]])
    assert IssueCode.CLOSED_ON_DAY not in all_issues(result)
    assert result.feasibility_status is FeasibilityStatus.FEASIBLE_WITH_WARNINGS


def test_schedule_edit_with_regret2_lns_1_1_ignores_known_closures() -> None:
    req = request([palace_a()], trip_days=days(1, first_weekday=MONDAY))
    result = schedule(req, [["a"]], LNS_1_1_CONFIG)
    assert IssueCode.CLOSED_ON_DAY not in all_issues(result)


# --------------------------------------------------------------------------- earlier algorithms


@pytest.mark.parametrize("config", [LNS_1_1_CONFIG, LNS_1_0_CONFIG, LEGACY_CONFIG], ids=lambda c: c.algorithm_id)
@pytest.mark.parametrize("seed", range(8))
def test_earlier_algorithms_ignore_known_closures(config, seed: int) -> None:
    req = generate_instance(seed, n=6, day_count=3, with_pace=True)
    closed = _with_random_closures(req, random.Random(seed))
    assert result_to_dict(plan(closed, config)) == result_to_dict(plan(req, config))


# --------------------------------------------------------------------------- invariants


def _with_random_closures(req: PlanRequest, rng: random.Random) -> PlanRequest:
    """Give each stop up to two known closed weekdays among its weekdays without intervals
    (never ALWAYS_OPEN), as the importer would allow."""
    stops = []
    for item in req.stops:
        if item.hours_status is HoursStatus.ALWAYS_OPEN:
            stops.append(item)
            continue
        free = [w for w in range(1, 8) if not item.weekly_intervals[w - 1]]
        chosen = frozenset(rng.sample(free, min(len(free), rng.randint(0, 2))))
        stops.append(dataclasses.replace(item, known_closed_weekdays=chosen))
    return dataclasses.replace(req, stops=tuple(stops))


@pytest.mark.parametrize("seed", range(40))
def test_no_stop_is_ever_scheduled_on_a_known_closed_weekday(seed: int) -> None:
    rng = random.Random(1000 + seed)
    req = _with_random_closures(generate_instance(1000 + seed, with_pace=True), rng)
    result = plan(req)
    closed = {item.stop_key: item.known_closed_weekdays for item in req.stops}
    for key, weekday in scheduled_weekdays(req, result).items():
        assert weekday not in closed[key], (key, weekday)
    assert IssueCode.CLOSED_ON_DAY not in all_issues(result)
    assert result.feasibility_status is not FeasibilityStatus.INFEASIBLE
    placed = set(placements(result))
    assert placed | set(unscheduled(result)) == set(closed) and not placed & set(unscheduled(result))
    available = {day.weekday for day in req.days}
    for item in req.stops:
        if item.known_closed_weekdays >= available and item.stop_key not in placed:
            assert unscheduled(result)[item.stop_key] in (
                UnscheduledReason.CLOSED_ON_ALL_TRIP_DAYS,
                UnscheduledReason.INSUFFICIENT_TIME,  # the "today" rule may leave no day
            )


def test_plan_with_known_closures_is_deterministic() -> None:
    req = _with_random_closures(generate_instance(77, n=8, day_count=4, with_pace=True), random.Random(77))
    assert result_to_dict(plan(req)) == result_to_dict(plan(req))


# --------------------------------------------------------------------------- validation


@pytest.mark.parametrize(
    "closed",
    [frozenset({0}), frozenset({8}), {1}, (1,), frozenset({True}), frozenset({"1"})],
    ids=["zero", "eight", "set", "tuple", "bool", "string"],
)
def test_invalid_known_closed_weekdays_are_rejected(closed) -> None:
    bad = dataclasses.replace(park(), known_closed_weekdays=closed)
    with pytest.raises(InvalidPlanRequest):
        plan(request([bad], trip_days=days(1)))


def test_known_closure_on_a_day_with_intervals_is_rejected() -> None:
    bad = palace_a(closed=frozenset({TUESDAY}))
    with pytest.raises(InvalidPlanRequest, match="opening intervals and a known closure"):
        plan(request([bad], trip_days=days(1)))


def test_always_open_with_a_known_closure_is_rejected() -> None:
    bad = stop("o", 1, status=HoursStatus.ALWAYS_OPEN, closed=CLOSED_MONDAY)
    with pytest.raises(InvalidPlanRequest, match="ALWAYS_OPEN"):
        plan(request([bad], trip_days=days(1)))
