"""Scheduler: a fixed day assignment and order → times and issues (ITINERARY_ENGINE §7.1).

This module is the single definition of the timing rules. The optimiser uses
``simulate_day`` as its feasibility oracle and objective evaluator; schedule edits (§7.5)
call ``schedule`` and receive every violation instead of a rejection.
"""

from __future__ import annotations

from collections.abc import Sequence

from app.planner.config import DEFAULT_CONFIG, PlannerConfig
from app.planner.model import (
    ISSUE_SEVERITY,
    DayPlan,
    FeasibilityStatus,
    HoursStatus,
    InvalidPlanRequest,
    IssueCode,
    LegSource,
    MatrixCell,
    PlanRequest,
    Priority,
    ReturnLeg,
    ScheduledStop,
    ScheduleMetrics,
    ScheduleResult,
    Severity,
    TripStyle,
)
from app.planner.validation import validate_request

# A day that starts today with less than this many minutes left is empty (DAY_ALREADY_ENDED).
DAY_ALREADY_ENDED_MIN = 60

# Hours handling, compiled to small integers for the hot path.
_VERIFIED, _UNVERIFIED, _OPEN = 0, 1, 2
# Outcome of the visit-start search.
_FITS, _OUTSIDE, _CLOSED, _CLOSES = 0, 1, 2, 3

# A plan is one tuple of matrix indices (1 … n) per day.
Plan = tuple[tuple[int, ...], ...]
# simulate_day summary: (feasible, travel_min, wait_min, outside_listed_hours, workload_min).
# workload_min is the day's active time: finish - departure from the start point (travel,
# visits and waits; BASE_CAMP includes the return leg); 0 for an empty day (§7.8).
DaySummary = tuple[bool, int, int, int, int]


def ceil5(minutes: int) -> int:
    return -(-minutes // 5) * 5


class Instance:
    """A validated request compiled into flat lists indexed by matrix position (0 = start)."""

    __slots__ = (
        "request",
        "n",
        "base_camp",
        "max_wait",
        "keys",
        "destination_ids",
        "high",
        "visit",
        "hours",
        "intervals",
        "closed",
        "defaulted",
        "cells",
        "travel",
        "day_numbers",
        "day_weekday",
        "day_start",
        "day_end",
        "day_ended",
        "available_days",
        "workload_target",
        "overload_weight",
    )

    def __init__(self, request: PlanRequest, config: PlannerConfig, *, workload: bool = True) -> None:
        self.request = request
        stops = request.stops
        self.n = len(stops)
        self.base_camp = TripStyle(request.trip_style) is TripStyle.BASE_CAMP
        self.max_wait = config.max_wait_min
        self.keys = [""] + [stop.stop_key for stop in stops]
        self.destination_ids = [0] + [stop.destination_id for stop in stops]
        self.high = [False] + [Priority(stop.priority) is Priority.HIGH for stop in stops]
        self.visit = [0] + [stop.visit_min for stop in stops]
        compiled = {
            HoursStatus.VERIFIED: _VERIFIED,
            HoursStatus.UNVERIFIED: _UNVERIFIED,
            HoursStatus.UNKNOWN: _OPEN,
            HoursStatus.ALWAYS_OPEN: _OPEN,
        }
        self.hours = [_OPEN] + [compiled[HoursStatus(stop.hours_status)] for stop in stops]
        self.intervals = [()] + [stop.weekly_intervals for stop in stops]
        # regret2-lns-1.2: weekdays each stop is known to be closed, whatever its hours status.
        # Empty for earlier algorithms, so their results are unchanged.
        no_closures: frozenset[int] = frozenset()
        self.closed = [no_closures] + [
            stop.known_closed_weekdays if config.uses_known_closures else no_closures
            for stop in stops
        ]
        self.defaulted = [False] + [stop.duration_defaulted for stop in stops]
        self.cells: tuple[tuple[MatrixCell, ...], ...] = request.matrix
        self.travel = [
            [cell.travel_min if (cell.exists or i == j) else None for j, cell in enumerate(row)]
            for i, row in enumerate(request.matrix)
        ]
        for i in range(self.n + 1):
            self.travel[i][i] = 0
        self.day_numbers = [day.day_number for day in request.days]
        self.day_weekday = [day.weekday for day in request.days]
        self.day_start = []
        self.day_end = []
        self.day_ended = []
        for index, day in enumerate(request.days):
            start, ended = day.start_min, False
            if index == 0 and request.today_now_min is not None:
                # "Trip starts today" (§7.1): start no earlier than now, rounded up to 5 minutes.
                start = max(start, ceil5(request.today_now_min))
                ended = day.end_min - start < DAY_ALREADY_ENDED_MIN
            self.day_start.append(start)
            self.day_end.append(day.end_min)
            self.day_ended.append(ended)
        self.available_days = [d for d in range(len(request.days)) if not self.day_ended[d]]
        # regret2-lns-1.1 (§7.8): comfortable daily workload for the request's pace and the
        # weight (percent) of each minute above it. Weight 0 = no workload term (earlier
        # algorithms, no pace given, or workload=False for the travel-only safeguard search),
        # which leaves every objective value unchanged.
        if workload and config.uses_workload and request.pace is not None:
            self.workload_target = config.workload_target_min(request.pace)
            self.overload_weight = config.overload_weight_percent
        else:
            self.workload_target = 0
            self.overload_weight = 0


def overload_cost(inst: Instance, workload_min: int) -> int:
    """Objective level 4 addition for one day (§7.8): weight × minutes above the comfortable
    target, in integer minutes rounded down. Always 0 when the workload term is off."""
    excess = workload_min - inst.workload_target
    if inst.overload_weight == 0 or excess <= 0:
        return 0
    return inst.overload_weight * excess // 100


def _visit_start(inst: Instance, i: int, weekday: int, earliest: int, first: bool) -> tuple[int, int]:
    """Earliest allowed visit start for stop ``i`` at or after ``earliest`` (§7.1 interval search)."""
    if weekday in inst.closed[i]:
        # regret2-lns-1.2: a known weekly closure applies whatever the hours status.
        return earliest, _CLOSED
    hours = inst.hours[i]
    if hours == _OPEN:  # UNKNOWN / ALWAYS_OPEN: no closure or availability inferred
        return earliest, _FITS
    intervals = inst.intervals[i][weekday - 1]
    if not intervals:
        # A verified weekday without rows is closed; an unverified one is unknown, not closed.
        return earliest, (_CLOSED if hours == _VERIFIED else _FITS)
    visit = inst.visit[i]
    for open_min, close_min in intervals:
        start = earliest if earliest > open_min else open_min
        if start + visit <= close_min:
            if hours == _UNVERIFIED and not first and start - earliest > inst.max_wait:
                # Honouring the listed period would need a wait above MAX_WAIT_MINUTES, so it is
                # not "possible" (S-1); later periods only wait longer.
                break
            return start, _FITS
    if hours == _VERIFIED:
        return earliest, _CLOSES
    return earliest, _OUTSIDE  # S-1: placed at arrival and flagged


def simulate_day(inst: Instance, d: int, start_pos: int, seq: tuple[int, ...]) -> DaySummary:
    """Feasibility and objective totals of day ``d`` (0-based) starting at ``start_pos``."""
    summary, _ = _simulate(inst, d, start_pos, seq, False)
    return summary


def _simulate(
    inst: Instance, d: int, start_pos: int, seq: tuple[int, ...], detail: bool
) -> tuple[DaySummary, DayPlan | None]:
    day_number = inst.day_numbers[d]
    ended = inst.day_ended[d]
    day_issues: list[IssueCode] = []
    if detail and ended:
        day_issues.append(IssueCode.DAY_ALREADY_ENDED)
    if not seq:
        plan = DayPlan(day_number, None, (), None, None, tuple(day_issues)) if detail else None
        return (True, 0, 0, 0, 0), plan

    weekday = inst.day_weekday[d]
    day_start = inst.day_start[d]
    max_wait = inst.max_wait
    travel_rows = inst.travel
    feasible = not ended  # a day that has already ended takes no stops
    travel = wait = outside = 0
    pos = start_pos
    clock = departure = 0
    stops: list[ScheduledStop] = []
    for k, i in enumerate(seq):
        leg = travel_rows[pos][i]
        no_route = leg is None
        if no_route:
            feasible = False
            leg = 0
        if k == 0:
            # Leave the start point later instead of waiting on site (H-5).
            visit_start, outcome = _visit_start(inst, i, weekday, day_start + leg, True)
            departure = visit_start - leg
            arrival, waited = visit_start, 0
        else:
            arrival = clock + leg
            visit_start, outcome = _visit_start(inst, i, weekday, arrival, False)
            waited = visit_start - arrival
        if outcome >= _CLOSED or waited > max_wait:
            feasible = False
        elif outcome == _OUTSIDE:
            outside += 1
        travel += leg
        wait += waited
        clock = visit_start + inst.visit[i]
        if detail:
            stops.append(_scheduled_stop(inst, pos, i, k, arrival, waited, visit_start, clock, outcome, no_route))
        pos = i

    return_leg = None
    if inst.base_camp:
        back = travel_rows[pos][0]
        back_missing = back is None
        if back_missing:
            feasible = False
            back = 0
        travel += back
        clock += back
        if detail:
            cell = inst.cells[pos][0]
            return_leg = ReturnLeg(
                None if back_missing else back,
                None if back_missing else cell.drive_min,
                None if back_missing else cell.distance_m,
                LegSource(cell.source),
            )
            if not back_missing and return_leg.source is LegSource.ESTIMATED:
                day_issues.append(IssueCode.TRAVEL_TIME_ESTIMATED)
            if back_missing:
                day_issues.append(IssueCode.NO_ROUTE)
    window_exceeded = ended or clock > inst.day_end[d]
    if window_exceeded:
        feasible = False
        if detail:
            day_issues.append(IssueCode.DAY_WINDOW_EXCEEDED)

    summary = (feasible, travel, wait, outside, clock - departure)
    if not detail:
        return summary, None
    return summary, DayPlan(day_number, departure, tuple(stops), return_leg, clock, tuple(day_issues))


def _scheduled_stop(
    inst: Instance,
    prev: int,
    i: int,
    k: int,
    arrival: int,
    waited: int,
    visit_start: int,
    leave: int,
    outcome: int,
    no_route: bool,
) -> ScheduledStop:
    cell = inst.cells[prev][i]
    source = LegSource(cell.source)
    issues: list[IssueCode] = []
    if inst.defaulted[i]:
        issues.append(IssueCode.VISIT_DURATION_DEFAULTED)
    if 0 < waited <= inst.max_wait:
        issues.append(IssueCode.WAITED_FOR_OPENING)
    status = HoursStatus(inst.request.stops[i - 1].hours_status)
    if status is HoursStatus.UNVERIFIED:
        issues.append(IssueCode.HOURS_UNVERIFIED)
    elif status is HoursStatus.UNKNOWN:
        issues.append(IssueCode.HOURS_UNKNOWN)
    if outcome == _OUTSIDE:
        issues.append(IssueCode.OUTSIDE_LISTED_HOURS)
    if not no_route and source is LegSource.ESTIMATED and prev != i:
        issues.append(IssueCode.TRAVEL_TIME_ESTIMATED)
    if outcome == _CLOSED:
        issues.append(IssueCode.CLOSED_ON_DAY)
    elif outcome == _CLOSES:
        issues.append(IssueCode.CLOSES_BEFORE_VISIT_ENDS)
    if waited > inst.max_wait:
        issues.append(IssueCode.WAIT_TOO_LONG)
    if no_route:
        issues.append(IssueCode.NO_ROUTE)
    return ScheduledStop(
        stop_key=inst.keys[i],
        destination_id=inst.destination_ids[i],
        sequence=k + 1,
        arrival_min=arrival,
        wait_min=waited,
        visit_start_min=visit_start,
        departure_min=leave,
        visit_min=inst.visit[i],
        leg_travel_min=None if no_route else inst.travel[prev][i],
        leg_drive_min=None if no_route else cell.drive_min,
        leg_distance_m=None if no_route else cell.distance_m,
        leg_source=source,
        issues=tuple(issues),
    )


def run_schedule(inst: Instance, plan: Plan) -> ScheduleResult:
    """Final Scheduler pass: every time and issue for a fixed plan."""
    days: list[DayPlan] = []
    pos = 0
    high = normal = outside = travel = wait = estimated = 0
    for d, seq in enumerate(plan):
        start = 0 if inst.base_camp else pos  # H-6
        (_, day_travel, day_wait, day_outside, _), day_plan = _simulate(inst, d, start, seq, True)
        assert day_plan is not None
        days.append(day_plan)
        travel += day_travel
        wait += day_wait
        outside += day_outside
        for i in seq:
            if inst.high[i]:
                high += 1
            else:
                normal += 1
        estimated += sum(IssueCode.TRAVEL_TIME_ESTIMATED in stop.issues for stop in day_plan.stops)
        estimated += IssueCode.TRAVEL_TIME_ESTIMATED in day_plan.issues
        if seq and not inst.base_camp:
            pos = seq[-1]
    metrics = ScheduleMetrics(high, normal, outside, travel, wait, estimated)
    return ScheduleResult(tuple(days), metrics, feasibility_of(tuple(days)))


def feasibility_of(days: Sequence[DayPlan]) -> FeasibilityStatus:
    """INFEASIBLE if any VIOLATION, else FEASIBLE_WITH_WARNINGS if any WARNING (§4.4)."""
    worst = None
    for day in days:
        codes = list(day.issues)
        for stop in day.stops:
            codes.extend(stop.issues)
        for code in codes:
            severity = ISSUE_SEVERITY[code]
            if severity is Severity.VIOLATION:
                return FeasibilityStatus.INFEASIBLE
            if severity is Severity.WARNING:
                worst = FeasibilityStatus.FEASIBLE_WITH_WARNINGS
    return worst or FeasibilityStatus.FEASIBLE


def schedule(
    request: PlanRequest,
    assignment: Sequence[Sequence[str]],
    config: PlannerConfig = DEFAULT_CONFIG,
) -> ScheduleResult:
    """Re-time a user-submitted assignment (stop keys per day) without reordering it (FR-063).

    Violations are reported as issues, never corrected. Stops not listed are left out.
    """
    validate_request(request)
    inst = Instance(request, config)
    if len(assignment) != len(request.days):
        raise InvalidPlanRequest("The assignment needs one sequence per trip day.")
    index_of = {key: i for i, key in enumerate(inst.keys) if i > 0}
    seen: dict[str, None] = {}
    plan: list[tuple[int, ...]] = []
    for sequence in assignment:
        day: list[int] = []
        for key in sequence:
            if key not in index_of:
                raise InvalidPlanRequest(f"Unknown stop_key {key!r}.")
            if key in seen:
                raise InvalidPlanRequest(f"Stop {key!r} appears more than once (H-1).")
            seen[key] = None
            day.append(index_of[key])
        plan.append(tuple(day))
    return run_schedule(inst, tuple(plan))
