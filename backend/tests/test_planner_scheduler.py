"""Scheduler unit tests with hand-calculated times (ITINERARY_ENGINE §11.1). Synthetic data only."""

from __future__ import annotations

import pytest

from app.planner import (
    DayWindow,
    FeasibilityStatus,
    HoursStatus,
    InvalidPlanRequest,
    IssueCode,
    LegSource,
    PlanRequest,
    TripStyle,
    schedule,
)
from tests.planner_support import days, hours, stop, uniform_matrix

OSRM = LegSource.OSRM
BASE = TripStyle.BASE_CAMP
TOURING = TripStyle.TOURING


def request(stops, *, style=BASE, trip_days=None, travel=30, source=OSRM, overrides=None, today=None):
    return PlanRequest(
        days=trip_days or days(1),
        stops=tuple(stops),
        matrix=uniform_matrix(len(stops) + 1, travel, source, overrides),
        trip_style=style,
        today_now_min=today,
    )


def only_day(result, index=0):
    return result.days[index]


def test_single_stop_base_camp_round_trip():
    result = schedule(request([stop("a", 1, visit=60)]), [["a"]])
    day = only_day(result)
    visit = day.stops[0]
    # 08:00 start, 30 min leg, 60 min visit, 30 min back.
    assert (day.departure_min, visit.arrival_min, visit.visit_start_min, visit.departure_min) == (480, 510, 510, 570)
    assert day.return_leg is not None and day.return_leg.travel_min == 30
    assert day.finish_min == 600
    assert visit.wait_min == 0 and visit.sequence == 1 and visit.issues == ()
    assert result.metrics.travel_min == 60 and result.feasibility_status is FeasibilityStatus.FEASIBLE


def test_first_stop_delays_departure_instead_of_waiting():
    opens_at_ten = stop("a", 1, status=HoursStatus.VERIFIED, weekly=hours((600, 1000)))
    day = only_day(schedule(request([opens_at_ten]), [["a"]]))
    visit = day.stops[0]
    assert day.departure_min == 570  # leaves later; no wait on site (H-5)
    assert (visit.arrival_min, visit.wait_min, visit.visit_start_min) == (600, 0, 600)
    assert IssueCode.WAITED_FOR_OPENING not in visit.issues


def test_mid_day_wait_up_to_the_limit_is_allowed():
    first = stop("a", 1, visit=60)
    later = stop("b", 2, status=HoursStatus.VERIFIED, weekly=hours((660, 1000)))
    result = schedule(request([first, later]), [["a", "b"]])
    second = only_day(result).stops[1]
    # a: 510–570; b: arrives 600, waits 60 (= MAX_WAIT_MINUTES), visits 660.
    assert (second.arrival_min, second.wait_min, second.visit_start_min) == (600, 60, 660)
    assert second.issues == (IssueCode.WAITED_FOR_OPENING,)
    assert result.feasibility_status is FeasibilityStatus.FEASIBLE
    assert result.metrics.wait_min == 60


def test_mid_day_wait_above_the_limit_is_a_violation():
    first = stop("a", 1, visit=60)
    later = stop("b", 2, status=HoursStatus.VERIFIED, weekly=hours((661, 1000)))
    result = schedule(request([first, later]), [["a", "b"]])
    second = only_day(result).stops[1]
    assert second.wait_min == 61
    assert second.issues == (IssueCode.WAIT_TOO_LONG,)
    assert result.feasibility_status is FeasibilityStatus.INFEASIBLE


def test_split_hours_use_the_first_interval_that_fits_the_whole_visit():
    split = stop("a", 1, visit=90, status=HoursStatus.VERIFIED, weekly=hours((540, 600), (720, 900)))
    visit = only_day(schedule(request([split]), [["a"]])).stops[0]
    assert visit.visit_start_min == 720  # 540 + 90 > 600, so the evening interval is used


def test_split_hours_morning_interval_when_it_fits():
    split = stop("a", 1, visit=45, status=HoursStatus.VERIFIED, weekly=hours((540, 600), (720, 900)))
    visit = only_day(schedule(request([split]), [["a"]])).stops[0]
    assert visit.visit_start_min == 540


def test_verified_weekday_without_hours_is_closed():
    # Day 1 is a Monday; the destination is open only on Tuesdays.
    closed = stop("a", 1, status=HoursStatus.VERIFIED, weekly=hours((480, 1000), weekdays=[2]))
    result = schedule(request([closed]), [["a"]])
    assert only_day(result).stops[0].issues == (IssueCode.CLOSED_ON_DAY,)
    assert result.feasibility_status is FeasibilityStatus.INFEASIBLE


def test_visit_that_would_end_after_closing_is_a_violation():
    short = stop("a", 1, visit=90, status=HoursStatus.VERIFIED, weekly=hours((480, 540)))
    result = schedule(request([short]), [["a"]])
    assert only_day(result).stops[0].issues == (IssueCode.CLOSES_BEFORE_VISIT_ENDS,)


def test_base_camp_return_leg_counts_and_can_exceed_the_window():
    long_visit = stop("a", 1, visit=540)
    result = schedule(request([long_visit], trip_days=days(1, 480, 1080)), [["a"]])
    day = only_day(result)
    # 480 + 30 + 540 = 1050, back at 1080: exactly the window end.
    assert day.finish_min == 1080 and day.issues == ()
    longer = stop("a", 1, visit=541)
    result = schedule(request([longer], trip_days=days(1, 480, 1080)), [["a"]])
    assert only_day(result).finish_min == 1081
    assert only_day(result).issues == (IssueCode.DAY_WINDOW_EXCEEDED,)
    assert result.feasibility_status is FeasibilityStatus.INFEASIBLE


def test_touring_day_finishes_at_the_last_stop_and_has_no_return_leg():
    result = schedule(request([stop("a", 1, visit=60)], style=TOURING), [["a"]])
    day = only_day(result)
    assert day.return_leg is None and day.finish_min == 570
    assert result.metrics.travel_min == 30


def test_touring_chains_days_through_an_empty_middle_day():
    a = stop("a", 1, visit=60)
    b = stop("b", 2, visit=60)
    # From the start (index 0) to b is 10 minutes; from a (index 1) to b is 45 minutes.
    overrides = {(0, 2): 10, (1, 2): 45}
    req = request([a, b], style=TOURING, trip_days=days(3), overrides=overrides)
    result = schedule(req, [["a"], [], ["b"]])
    day1, day2, day3 = result.days
    assert day2.stops == () and day2.departure_min is None and day2.finish_min is None
    assert day3.stops[0].leg_travel_min == 45  # day 3 starts where day 1 ended (H-6)
    assert (day3.departure_min, day3.stops[0].arrival_min) == (480, 525)


def test_base_camp_days_all_start_at_the_start_location():
    a = stop("a", 1, visit=60)
    b = stop("b", 2, visit=60)
    req = request([a, b], style=BASE, trip_days=days(2), overrides={(0, 2): 10, (1, 2): 45})
    result = schedule(req, [["a"], ["b"]])
    assert result.days[1].stops[0].leg_travel_min == 10


def test_trip_starting_today_starts_no_earlier_than_now_rounded_up():
    req = request([stop("a", 1, visit=60)], today=903)  # 15:03 → 15:05
    day = only_day(schedule(req, [["a"]]))
    assert day.departure_min == 905
    assert day.stops[0].visit_start_min == 935
    assert day.issues == ()


def test_day_already_ended_when_less_than_an_hour_is_left():
    req = request([stop("a", 1, visit=30)], trip_days=days(1, 480, 1080), today=1030)
    result = schedule(req, [[]])
    assert only_day(result).issues == (IssueCode.DAY_ALREADY_ENDED,)
    assert result.feasibility_status is FeasibilityStatus.FEASIBLE
    # A stop placed on such a day by an edit is reported, not silently accepted.
    result = schedule(req, [["a"]])
    assert only_day(result).issues == (IssueCode.DAY_ALREADY_ENDED, IssueCode.DAY_WINDOW_EXCEEDED)
    assert result.feasibility_status is FeasibilityStatus.INFEASIBLE


def test_unverified_hours_met_raise_only_hours_unverified():
    unverified = stop("a", 1, visit=60, status=HoursStatus.UNVERIFIED, weekly=hours((600, 700)))
    result = schedule(request([unverified]), [["a"]])
    visit = only_day(result).stops[0]
    assert visit.visit_start_min == 600
    assert visit.issues == (IssueCode.HOURS_UNVERIFIED,)
    assert result.feasibility_status is FeasibilityStatus.FEASIBLE_WITH_WARNINGS
    assert result.metrics.outside_listed_hours == 0


def test_unverified_hours_not_met_place_the_visit_at_arrival_with_a_warning():
    unverified = stop("a", 1, visit=120, status=HoursStatus.UNVERIFIED, weekly=hours((600, 700)))
    result = schedule(request([unverified]), [["a"]])
    visit = only_day(result).stops[0]
    assert visit.visit_start_min == 510
    assert visit.issues == (IssueCode.HOURS_UNVERIFIED, IssueCode.OUTSIDE_LISTED_HOURS)
    assert result.metrics.outside_listed_hours == 1
    assert result.feasibility_status is FeasibilityStatus.FEASIBLE_WITH_WARNINGS


def test_unverified_weekday_without_listed_hours_is_not_closed():
    unverified = stop("a", 1, status=HoursStatus.UNVERIFIED, weekly=hours((600, 700), weekdays=[2]))
    visit = only_day(schedule(request([unverified]), [["a"]])).stops[0]
    assert visit.visit_start_min == 510
    assert visit.issues == (IssueCode.HOURS_UNVERIFIED,)  # no OUTSIDE_LISTED_HOURS (S-1)


def test_unverified_hours_needing_a_long_wait_are_not_honoured():
    first = stop("a", 1, visit=60)
    later = stop("b", 2, visit=60, status=HoursStatus.UNVERIFIED, weekly=hours((700, 900)))
    result = schedule(request([first, later]), [["a", "b"]])
    second = only_day(result).stops[1]
    # Arrives 600; honouring 11:40 would mean a 100-minute wait, so it is placed at arrival.
    assert (second.visit_start_min, second.wait_min) == (600, 0)
    assert second.issues == (IssueCode.HOURS_UNVERIFIED, IssueCode.OUTSIDE_LISTED_HOURS)
    assert result.feasibility_status is FeasibilityStatus.FEASIBLE_WITH_WARNINGS


def test_unknown_hours_place_the_visit_at_arrival():
    unknown = stop("a", 1, status=HoursStatus.UNKNOWN)
    visit = only_day(schedule(request([unknown]), [["a"]])).stops[0]
    assert visit.visit_start_min == 510 and visit.issues == (IssueCode.HOURS_UNKNOWN,)


def test_estimated_legs_are_flagged_on_stops_and_return_legs():
    result = schedule(request([stop("a", 1)], source=LegSource.ESTIMATED), [["a"]])
    day = only_day(result)
    assert day.stops[0].leg_source is LegSource.ESTIMATED
    assert day.stops[0].issues == (IssueCode.TRAVEL_TIME_ESTIMATED,)
    assert day.issues == (IssueCode.TRAVEL_TIME_ESTIMATED,)
    assert result.metrics.estimated_legs == 2
    assert result.feasibility_status is FeasibilityStatus.FEASIBLE_WITH_WARNINGS


def test_osrm_legs_are_not_flagged():
    result = schedule(request([stop("a", 1)], source=LegSource.OSRM), [["a"]])
    assert result.metrics.estimated_legs == 0
    assert only_day(result).stops[0].leg_source is LegSource.OSRM


def test_defaulted_visit_duration_is_reported():
    visit = only_day(schedule(request([stop("a", 1, defaulted=True)]), [["a"]])).stops[0]
    assert visit.issues == (IssueCode.VISIT_DURATION_DEFAULTED,)


def test_missing_route_into_a_stop_is_a_violation_in_edit_mode():
    a, b = stop("a", 1), stop("b", 2)
    req = request([a, b], overrides={(1, 2): None})
    result = schedule(req, [["a", "b"]])
    second = only_day(result).stops[1]
    assert second.issues == (IssueCode.NO_ROUTE,)
    assert (second.leg_travel_min, second.leg_drive_min, second.leg_distance_m) == (None, None, None)
    assert result.feasibility_status is FeasibilityStatus.INFEASIBLE


def test_missing_return_route_is_a_day_violation():
    req = request([stop("a", 1)], overrides={(1, 0): None})
    result = schedule(req, [["a"]])
    day = only_day(result)
    assert day.issues == (IssueCode.NO_ROUTE,)
    assert day.return_leg is not None and day.return_leg.travel_min is None


def test_edits_are_returned_in_the_submitted_order_with_every_violation():
    """AC-026 (planner part): the submitted order is kept and every violation is reported."""
    early = stop("early", 1, visit=60, status=HoursStatus.VERIFIED, weekly=hours((480, 600)))
    late = stop("late", 2, visit=60, status=HoursStatus.VERIFIED, weekly=hours((480, 1080)))
    result = schedule(request([early, late], trip_days=days(1, 480, 1080)), [["late", "early"]])
    keys = [s.stop_key for s in only_day(result).stops]
    assert keys == ["late", "early"]
    # late 510–570, early arrives 600: 600 + 60 > 600 → closes before the visit ends.
    assert only_day(result).stops[1].issues == (IssueCode.CLOSES_BEFORE_VISIT_ENDS,)
    assert result.feasibility_status is FeasibilityStatus.INFEASIBLE


@pytest.mark.parametrize(
    "assignment, message",
    [
        ([["a"], []], "one sequence per trip day"),
        ([["zz"]], "Unknown stop_key"),
        ([["a", "a"]], "more than once"),
    ],
)
def test_schedule_rejects_malformed_assignments(assignment, message):
    with pytest.raises(InvalidPlanRequest, match=message):
        schedule(request([stop("a", 1)]), assignment)


def test_weekday_follows_the_day_window():
    # The destination is open only on Wednesdays (3); a trip starting on Tuesday (2), day 2 = Wednesday.
    wednesday_only = stop("a", 1, status=HoursStatus.VERIFIED, weekly=hours((480, 1000), weekdays=[3]))
    trip = (DayWindow(1, 2, 480, 1080), DayWindow(2, 3, 480, 1080))
    result = schedule(request([wednesday_only], trip_days=trip), [[], ["a"]])
    assert result.feasibility_status is FeasibilityStatus.FEASIBLE
    result = schedule(request([wednesday_only], trip_days=trip), [["a"], []])
    assert result.feasibility_status is FeasibilityStatus.INFEASIBLE
