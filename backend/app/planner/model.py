"""Planner value types (ITINERARY_ENGINE §4).

The planner keeps its own string enums instead of importing ``app.db.models.enums``
so that the package has no database dependency (NFR-015). Member values equal the
API and database names. All times are integer minutes since 00:00 IST.
"""

from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum

MINUTES_PER_DAY = 1440
MAX_TRIP_DAYS = 14
MAX_STOPS = 20
# ISO weekday numbers 1 (Monday) … 7 (Sunday), as in destination_opening_hours.day_of_week.
WEEKDAYS = 7


class Priority(StrEnum):
    HIGH = "HIGH"
    NORMAL = "NORMAL"


class HoursStatus(StrEnum):
    VERIFIED = "VERIFIED"
    UNVERIFIED = "UNVERIFIED"
    UNKNOWN = "UNKNOWN"
    ALWAYS_OPEN = "ALWAYS_OPEN"


class TripStyle(StrEnum):
    BASE_CAMP = "BASE_CAMP"
    TOURING = "TOURING"


class Pace(StrEnum):
    RELAXED = "RELAXED"
    MODERATE = "MODERATE"
    PACKED = "PACKED"


class LegSource(StrEnum):
    OSRM = "OSRM"
    ESTIMATED = "ESTIMATED"
    # Legacy Google Routes values; appear only in itineraries stored before Phase 1.5
    # (edits). New routing never produces them.
    ROUTES_API = "ROUTES_API"


class Severity(StrEnum):
    INFO = "INFO"
    WARNING = "WARNING"
    VIOLATION = "VIOLATION"


class IssueCode(StrEnum):
    """Issue codes (ITINERARY_ENGINE §4.4). Declaration order is the output order."""

    VISIT_DURATION_DEFAULTED = "VISIT_DURATION_DEFAULTED"
    VISIT_DURATION_CAPPED = "VISIT_DURATION_CAPPED"  # added by the itinerary service, never by the planner
    WAITED_FOR_OPENING = "WAITED_FOR_OPENING"
    DAY_ALREADY_ENDED = "DAY_ALREADY_ENDED"
    HOURS_UNVERIFIED = "HOURS_UNVERIFIED"
    HOURS_UNKNOWN = "HOURS_UNKNOWN"
    OUTSIDE_LISTED_HOURS = "OUTSIDE_LISTED_HOURS"
    TRAVEL_TIME_ESTIMATED = "TRAVEL_TIME_ESTIMATED"
    DESTINATION_INACTIVE = "DESTINATION_INACTIVE"  # added by the itinerary service, never by the planner
    CLOSED_ON_DAY = "CLOSED_ON_DAY"
    CLOSES_BEFORE_VISIT_ENDS = "CLOSES_BEFORE_VISIT_ENDS"
    WAIT_TOO_LONG = "WAIT_TOO_LONG"
    NO_ROUTE = "NO_ROUTE"
    DAY_WINDOW_EXCEEDED = "DAY_WINDOW_EXCEEDED"


ISSUE_SEVERITY: dict[IssueCode, Severity] = {
    IssueCode.VISIT_DURATION_DEFAULTED: Severity.INFO,
    IssueCode.VISIT_DURATION_CAPPED: Severity.INFO,
    IssueCode.WAITED_FOR_OPENING: Severity.INFO,
    IssueCode.DAY_ALREADY_ENDED: Severity.INFO,
    IssueCode.HOURS_UNVERIFIED: Severity.WARNING,
    IssueCode.HOURS_UNKNOWN: Severity.WARNING,
    IssueCode.OUTSIDE_LISTED_HOURS: Severity.WARNING,
    IssueCode.TRAVEL_TIME_ESTIMATED: Severity.WARNING,
    IssueCode.DESTINATION_INACTIVE: Severity.WARNING,
    IssueCode.CLOSED_ON_DAY: Severity.VIOLATION,
    IssueCode.CLOSES_BEFORE_VISIT_ENDS: Severity.VIOLATION,
    IssueCode.WAIT_TOO_LONG: Severity.VIOLATION,
    IssueCode.NO_ROUTE: Severity.VIOLATION,
    IssueCode.DAY_WINDOW_EXCEEDED: Severity.VIOLATION,
}


class UnscheduledReason(StrEnum):
    """Why a requested destination was not placed (ITINERARY_ENGINE §4.3)."""

    CLOSED_ON_ALL_TRIP_DAYS = "CLOSED_ON_ALL_TRIP_DAYS"
    VISIT_LONGER_THAN_OPENING = "VISIT_LONGER_THAN_OPENING"
    VISIT_LONGER_THAN_DAY = "VISIT_LONGER_THAN_DAY"
    UNREACHABLE = "UNREACHABLE"
    TOO_FAR_FOR_DAY = "TOO_FAR_FOR_DAY"
    INSUFFICIENT_TIME = "INSUFFICIENT_TIME"


class FeasibilityStatus(StrEnum):
    FEASIBLE = "FEASIBLE"
    FEASIBLE_WITH_WARNINGS = "FEASIBLE_WITH_WARNINGS"
    INFEASIBLE = "INFEASIBLE"


class InvalidPlanRequest(ValueError):
    """The request breaks a structural rule; the itinerary service validates first (AC-020)."""


class PlannerAborted(Exception):
    """The safety abort fired (ITINERARY_ENGINE §7.4). No itinerary of any kind is returned."""

    def __init__(self, evaluations_used: int) -> None:
        super().__init__(f"Planner aborted after {evaluations_used} evaluations.")
        self.evaluations_used = evaluations_used


Interval = tuple[int, int]
NO_HOURS: tuple[tuple[Interval, ...], ...] = ((),) * WEEKDAYS


# --------------------------------------------------------------------------- input


@dataclass(frozen=True, slots=True)
class DayWindow:
    """One trip day. ``weekday`` is ISO (1 = Monday). The window is [start_min, end_min]."""

    day_number: int
    weekday: int
    start_min: int
    end_min: int


@dataclass(frozen=True, slots=True)
class StopInput:
    """A requested destination. ``visit_min`` is already pace-adjusted (preprocess.visit_minutes).

    ``weekly_intervals[w - 1]`` holds the sorted, non-overlapping opening intervals of ISO
    weekday ``w``. Only ``VERIFIED`` and ``UNVERIFIED`` hours have intervals (TECHNICAL_DESIGN §B5).

    ``known_closed_weekdays`` holds the ISO weekdays on which a cited source says the
    destination is closed (planner 1.2). It is independent of ``hours_status``: from
    ``regret2-lns-1.2`` the stop is never scheduled on those weekdays, while a weekday without
    intervals stays unknown (not closed) unless the hours are ``VERIFIED``. Earlier algorithms
    ignore it. A known closed weekday has no intervals (the importer enforces this).
    """

    stop_key: str
    destination_id: int
    priority: Priority
    visit_min: int
    duration_defaulted: bool
    hours_status: HoursStatus
    weekly_intervals: tuple[tuple[Interval, ...], ...] = NO_HOURS
    known_closed_weekdays: frozenset[int] = frozenset()


@dataclass(frozen=True, slots=True)
class MatrixCell:
    """One ordered leg. ``travel_min`` is buffered (preprocess.buffered_travel_minutes);
    ``drive_min`` and ``distance_m`` are the raw routing values. A leg without a route has
    ``exists=False`` and no values (H-7)."""

    travel_min: int | None
    drive_min: int | None
    distance_m: int | None
    exists: bool
    source: LegSource


@dataclass(frozen=True, slots=True)
class PlanRequest:
    """Planner input (ITINERARY_ENGINE §4.1). Matrix index 0 is the start location and
    index ``k`` is ``stops[k - 1]``.

    ``today_now_min`` is set by the itinerary service only when the trip starts today: the
    current IST time in minutes. The planner itself never reads a clock.

    ``pace`` selects the comfortable daily workload target of ``regret2-lns-1.1`` and
    ``regret2-lns-1.2`` (§7.8). Visit
    minutes and the matrix are already pace-adjusted; without a pace (``None``) no workload
    term applies. Earlier algorithms ignore it.
    """

    days: tuple[DayWindow, ...]
    stops: tuple[StopInput, ...]
    matrix: tuple[tuple[MatrixCell, ...], ...]
    trip_style: TripStyle
    today_now_min: int | None = None
    pace: Pace | None = None


# --------------------------------------------------------------------------- output


@dataclass(frozen=True, slots=True)
class ScheduledStop:
    stop_key: str
    destination_id: int
    sequence: int
    arrival_min: int
    wait_min: int
    visit_start_min: int
    departure_min: int
    visit_min: int
    leg_travel_min: int | None
    leg_drive_min: int | None
    leg_distance_m: int | None
    leg_source: LegSource
    issues: tuple[IssueCode, ...]


@dataclass(frozen=True, slots=True)
class ReturnLeg:
    """``BASE_CAMP`` only: last stop back to the start location."""

    travel_min: int | None
    drive_min: int | None
    distance_m: int | None
    source: LegSource


@dataclass(frozen=True, slots=True)
class DayPlan:
    day_number: int
    departure_min: int | None
    stops: tuple[ScheduledStop, ...]
    return_leg: ReturnLeg | None
    finish_min: int | None
    issues: tuple[IssueCode, ...]


@dataclass(frozen=True, slots=True)
class UnscheduledStop:
    stop_key: str
    destination_id: int
    reason: UnscheduledReason


@dataclass(frozen=True, slots=True)
class ScheduleMetrics:
    scheduled_high: int
    scheduled_normal: int
    outside_listed_hours: int
    travel_min: int
    wait_min: int
    estimated_legs: int


@dataclass(frozen=True, slots=True)
class ScheduleResult:
    """Scheduler output for a fixed assignment (schedule edits, ITINERARY_ENGINE §7.5)."""

    days: tuple[DayPlan, ...]
    metrics: ScheduleMetrics
    feasibility_status: FeasibilityStatus


@dataclass(frozen=True, slots=True)
class PlanMetrics:
    scheduled_high: int
    scheduled_normal: int
    outside_listed_hours: int
    travel_min: int
    wait_min: int
    estimated_legs: int
    evaluations_used: int
    budget_exhausted: bool


@dataclass(frozen=True, slots=True)
class PlanResult:
    """Planner output (ITINERARY_ENGINE §4.2). Every requested stop is either in a day or in
    ``unscheduled`` (FR-053)."""

    days: tuple[DayPlan, ...]
    unscheduled: tuple[UnscheduledStop, ...]
    metrics: PlanMetrics
    algorithm_version: str
    feasibility_status: FeasibilityStatus
