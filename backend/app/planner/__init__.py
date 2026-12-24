"""Itinerary planner (ITINERARY_ENGINE; TECHNICAL_DESIGN M-3).

Default algorithm ``regret2-lns-1.2``: ``regret2-lns-1.1`` (ITINERARY_ENGINE §7.8:
``regret2-lns-1.0`` plus a pace-aware daily workload term) plus known weekly closures
(``StopInput.known_closed_weekdays``). ``regret2-lns-1.1`` stays selectable with
``LNS_1_1_CONFIG``, ``regret2-lns-1.0`` with ``LNS_1_0_CONFIG`` and the original
``regret2-ls-1.0`` with ``LEGACY_CONFIG``.

Pure Python: no FastAPI, database, network, clock, randomness or environment access
(NFR-015, NFR-018). The itinerary service (Phase 7) builds a ``PlanRequest`` from validated
input, destination data and the routing matrix, then calls ``plan`` or, for edits, ``schedule``.
"""

from app.planner.config import (
    ALGORITHM_ID,
    DEFAULT_CONFIG,
    LEGACY_CONFIG,
    LNS_1_0_CONFIG,
    LNS_1_1_CONFIG,
    PlannerConfig,
)
from app.planner.model import (
    DayPlan,
    DayWindow,
    FeasibilityStatus,
    HoursStatus,
    InvalidPlanRequest,
    IssueCode,
    LegSource,
    MatrixCell,
    Pace,
    PlanMetrics,
    PlannerAborted,
    PlanRequest,
    PlanResult,
    Priority,
    ReturnLeg,
    ScheduledStop,
    ScheduleMetrics,
    ScheduleResult,
    Severity,
    StopInput,
    TripStyle,
    UnscheduledReason,
    UnscheduledStop,
)
from app.planner.optimiser import plan
from app.planner.preprocess import RawLeg, build_matrix, buffered_travel_minutes, visit_minutes
from app.planner.scheduler import schedule
from app.planner.serialize import result_to_dict, result_to_json

__all__ = [
    "ALGORITHM_ID",
    "DEFAULT_CONFIG",
    "DayPlan",
    "LEGACY_CONFIG",
    "LNS_1_0_CONFIG",
    "LNS_1_1_CONFIG",
    "DayWindow",
    "FeasibilityStatus",
    "HoursStatus",
    "InvalidPlanRequest",
    "IssueCode",
    "LegSource",
    "MatrixCell",
    "Pace",
    "PlanMetrics",
    "PlanRequest",
    "PlanResult",
    "PlannerAborted",
    "PlannerConfig",
    "Priority",
    "RawLeg",
    "ReturnLeg",
    "ScheduleMetrics",
    "ScheduleResult",
    "ScheduledStop",
    "Severity",
    "StopInput",
    "TripStyle",
    "UnscheduledReason",
    "UnscheduledStop",
    "build_matrix",
    "buffered_travel_minutes",
    "plan",
    "result_to_dict",
    "result_to_json",
    "schedule",
    "visit_minutes",
]
