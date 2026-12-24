"""Planner configuration and its fingerprint (ITINERARY_ENGINE §7.4).

``PlannerConfig`` holds every value that can change a result. Its canonical JSON (sorted
keys) is hashed with SHA-256; the first 8 hex characters form the fingerprint stored in
``algorithm_version``. All values are integers so that no float formatting can change the
fingerprint: factors are stored in percent.

Four algorithms exist (ITINERARY_ENGINE §7, §7.7, §7.8):

* ``regret2-lns-1.2`` — the default: ``regret2-lns-1.1`` plus known weekly closures. A stop is
  never scheduled on a weekday its destination is known to be closed (``StopInput.
  known_closed_weekdays``), whatever its opening-hours status, and a stop closed on every
  available trip day is ``CLOSED_ON_ALL_TRIP_DAYS``. Objectives, calibration and search are
  those of ``regret2-lns-1.1``; for stops without known closures the results are identical.
* ``regret2-lns-1.1`` — ``regret2-lns-1.0`` with a pace-aware daily workload term
  in objective level 4 (§3.3, §7.8). Comfortable daily targets are soft: they are never a
  feasibility rule and never leave a destination unscheduled. Kept selectable
  (``LNS_1_1_CONFIG``); its canonical JSON, and so its fingerprint ``f69eb9a7``, is unchanged.
  Known closures are ignored.
* ``regret2-lns-1.0`` — regret-2 construction, local search with a day-swap move, then
  deterministic destroy-and-repair (large neighbourhood search) that never discards the best
  plan found. Kept selectable (``LNS_1_0_CONFIG``); its canonical JSON, and so its fingerprint
  ``26392fce``, is unchanged.
* ``regret2-ls-1.0`` — the original Phase 5 algorithm, kept selectable (``LEGACY_CONFIG``) so
  its measured results and regression fixtures stay reproducible. Its canonical JSON, and so its
  fingerprint, is unchanged.
"""

from __future__ import annotations

import hashlib
import json
from dataclasses import dataclass

from app.planner.model import Pace

ALGORITHM_REGRET2_LS_1_0 = "regret2-ls-1.0"
ALGORITHM_REGRET2_LNS_1_0 = "regret2-lns-1.0"
ALGORITHM_REGRET2_LNS_1_1 = "regret2-lns-1.1"
ALGORITHM_REGRET2_LNS_1_2 = "regret2-lns-1.2"
ALGORITHM_ID = ALGORITHM_REGRET2_LNS_1_2
KNOWN_ALGORITHMS = (
    ALGORITHM_REGRET2_LS_1_0,
    ALGORITHM_REGRET2_LNS_1_0,
    ALGORITHM_REGRET2_LNS_1_1,
    ALGORITHM_REGRET2_LNS_1_2,
)

MOVE_INSERT_UNSCHEDULED = "INSERT_UNSCHEDULED"
MOVE_REPLACE = "REPLACE"
MOVE_RELOCATE = "RELOCATE"
MOVE_SWAP = "SWAP"
MOVE_TWO_OPT = "TWO_OPT"
MOVE_OR_OPT = "OR_OPT"
MOVE_DAY_SWAP = "DAY_SWAP"
LEGACY_MOVE_ORDER = (
    MOVE_INSERT_UNSCHEDULED,
    MOVE_REPLACE,
    MOVE_RELOCATE,
    MOVE_SWAP,
    MOVE_TWO_OPT,
    MOVE_OR_OPT,
)
DEFAULT_MOVE_ORDER = LEGACY_MOVE_ORDER + (MOVE_DAY_SWAP,)
KNOWN_MOVES = frozenset(DEFAULT_MOVE_ORDER)

# Fields that exist only from regret2-lns-1.0; they are left out of the legacy canonical JSON.
_LNS_FIELDS = ("destroy_max_stops", "exact_repair_cap")
# Fields that exist only from regret2-lns-1.1; they are left out of the canonical JSON of the
# earlier algorithms, so their fingerprints are unchanged.
_WORKLOAD_FIELDS = (
    "workload_target_min_relaxed",
    "workload_target_min_moderate",
    "workload_target_min_packed",
    "overload_weight_percent",
)


def _require_int(name: str, value: object, minimum: int) -> None:
    if type(value) is not int or value < minimum:
        raise ValueError(f"{name} must be an integer ≥ {minimum}.")


@dataclass(frozen=True, slots=True)
class PlannerConfig:
    algorithm_id: str = ALGORITHM_ID
    # Search stops after this many Scheduler evaluations (§7.4); construction always completes.
    evaluation_budget: int = 50_000
    max_wait_min: int = 60
    outside_penalty: int = 10_000
    # travel_min = ceil(drive_min × 1.15) + transition (§5.2).
    buffer_factor_percent: int = 115
    pace_factor_percent_relaxed: int = 125
    pace_factor_percent_moderate: int = 100
    pace_factor_percent_packed: int = 85
    transition_min_relaxed: int = 20
    transition_min_moderate: int = 15
    transition_min_packed: int = 10
    move_order: tuple[str, ...] = DEFAULT_MOVE_ORDER
    # Fallback estimator constants (§5.3): part of the configuration because estimates
    # enter the matrix. app.routing.estimator.EstimatorParams takes the same values.
    estimator_circuity_percent: int = 140
    estimator_avg_speed_kmh: int = 35
    # regret2-lns-1.0 only (§7.7): destroy sets of 1 … destroy_max_stops scheduled stops; a
    # repair is enumerated exactly when its estimated enumeration size is at most
    # exact_repair_cap evaluations, otherwise regret-2 insertion repairs it.
    destroy_max_stops: int = 3
    exact_repair_cap: int = 5_000
    # regret2-lns-1.1 and 1.2 (§7.8): comfortable daily workload per pace, in minutes from leaving
    # the day's start point to the day's finish (travel + visits + waits). Soft targets, not
    # limits: a day may exceed its target whenever the window allows. Each minute above the
    # target adds overload_weight_percent / 100 minutes to objective level 4 (per day, rounded
    # down), so the planner accepts at most 1.5 extra travel minutes per over-target minute it
    # removes. Calibrated on synthetic scenarios and hold-out corpora (§7.8); provisional
    # planning assumptions (DEVELOPMENT_PLAN A-17), not measured visitor behaviour.
    workload_target_min_relaxed: int = 360
    workload_target_min_moderate: int = 480
    workload_target_min_packed: int = 600
    overload_weight_percent: int = 150

    def __post_init__(self) -> None:
        if self.algorithm_id not in KNOWN_ALGORITHMS:
            raise ValueError(f"algorithm_id must be one of {', '.join(KNOWN_ALGORITHMS)}.")
        _require_int("evaluation_budget", self.evaluation_budget, 0)
        _require_int("max_wait_min", self.max_wait_min, 0)
        _require_int("outside_penalty", self.outside_penalty, 0)
        _require_int("buffer_factor_percent", self.buffer_factor_percent, 100)
        for name in (
            "pace_factor_percent_relaxed",
            "pace_factor_percent_moderate",
            "pace_factor_percent_packed",
            "estimator_circuity_percent",
            "estimator_avg_speed_kmh",
            "destroy_max_stops",
        ):
            _require_int(name, getattr(self, name), 1)
        for name in (
            "transition_min_relaxed",
            "transition_min_moderate",
            "transition_min_packed",
            "exact_repair_cap",
            "overload_weight_percent",
        ):
            _require_int(name, getattr(self, name), 0)
        for name in (
            "workload_target_min_relaxed",
            "workload_target_min_moderate",
            "workload_target_min_packed",
        ):
            _require_int(name, getattr(self, name), 1)
        moves = self.move_order
        if (
            not isinstance(moves, tuple)
            or not moves
            or len(set(moves)) != len(moves)
            or any(move not in KNOWN_MOVES for move in moves)
        ):
            raise ValueError("move_order must be a non-empty tuple of distinct known moves.")

    @property
    def is_legacy(self) -> bool:
        return self.algorithm_id == ALGORITHM_REGRET2_LS_1_0

    @property
    def uses_workload(self) -> bool:
        """Whether objective level 4 includes the daily overload term (regret2-lns-1.1, 1.2)."""
        return self.algorithm_id in (ALGORITHM_REGRET2_LNS_1_1, ALGORITHM_REGRET2_LNS_1_2)

    @property
    def uses_known_closures(self) -> bool:
        """Whether known weekly closures block a weekday (regret2-lns-1.2). Earlier algorithms
        ignore ``StopInput.known_closed_weekdays``, so their results are unchanged."""
        return self.algorithm_id == ALGORITHM_REGRET2_LNS_1_2

    def pace_factor_percent(self, pace: Pace) -> int:
        return {
            Pace.RELAXED: self.pace_factor_percent_relaxed,
            Pace.MODERATE: self.pace_factor_percent_moderate,
            Pace.PACKED: self.pace_factor_percent_packed,
        }[Pace(pace)]

    def transition_min(self, pace: Pace) -> int:
        return {
            Pace.RELAXED: self.transition_min_relaxed,
            Pace.MODERATE: self.transition_min_moderate,
            Pace.PACKED: self.transition_min_packed,
        }[Pace(pace)]

    def workload_target_min(self, pace: Pace) -> int:
        return {
            Pace.RELAXED: self.workload_target_min_relaxed,
            Pace.MODERATE: self.workload_target_min_moderate,
            Pace.PACKED: self.workload_target_min_packed,
        }[Pace(pace)]

    def canonical_json(self) -> str:
        values = {name: getattr(self, name) for name in self.__slots__}
        values["move_order"] = list(self.move_order)
        if self.is_legacy:
            for name in _LNS_FIELDS:
                del values[name]
        if not self.uses_workload:
            for name in _WORKLOAD_FIELDS:
                del values[name]
        return json.dumps(values, sort_keys=True, separators=(",", ":"), ensure_ascii=True)

    @property
    def fingerprint(self) -> str:
        return hashlib.sha256(self.canonical_json().encode("ascii")).hexdigest()[:8]

    @property
    def algorithm_version(self) -> str:
        """For example ``regret2-lns-1.0+3f9a1b2c`` (itineraries.algorithm_version, VARCHAR(40))."""
        return f"{self.algorithm_id}+{self.fingerprint}"


DEFAULT_CONFIG = PlannerConfig()
# regret2-lns-1.1 with its accepted defaults (fingerprint f69eb9a7), kept selectable.
LNS_1_1_CONFIG = PlannerConfig(algorithm_id=ALGORITHM_REGRET2_LNS_1_1)
# regret2-lns-1.0 with its accepted defaults (fingerprint 26392fce), kept selectable.
LNS_1_0_CONFIG = PlannerConfig(algorithm_id=ALGORITHM_REGRET2_LNS_1_0)
# The original Phase 5 algorithm with its original defaults (fingerprint 05f644a3).
LEGACY_CONFIG = PlannerConfig(algorithm_id=ALGORITHM_REGRET2_LS_1_0, move_order=LEGACY_MOVE_ORDER)
