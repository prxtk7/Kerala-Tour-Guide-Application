"""Pre-processing: visit minutes and buffered travel minutes (ITINERARY_ENGINE §5.1, §5.2).

Integer arithmetic only. The itinerary service calls these when it builds a ``PlanRequest``
from destination data and the routing matrix.
"""

from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass

from app.planner.config import DEFAULT_CONFIG, PlannerConfig
from app.planner.model import LegSource, MatrixCell, Pace

MIN_VISIT_MIN = 5


def visit_minutes(
    base_min: int,
    pace: Pace,
    config: PlannerConfig = DEFAULT_CONFIG,
    override_min: int | None = None,
) -> int:
    """``round_to_5(base × pace_factor)`` (half up), at least 5 minutes; an override replaces it."""
    if override_min is not None:
        if type(override_min) is not int or override_min < 1:
            raise ValueError("override_min must be a positive integer.")
        return override_min
    if type(base_min) is not int or base_min < 1:
        raise ValueError("base_min must be a positive integer.")
    hundredths = base_min * config.pace_factor_percent(pace)
    return max(MIN_VISIT_MIN, (hundredths + 250) // 500 * 5)


def buffered_travel_minutes(drive_min: int, pace: Pace, config: PlannerConfig = DEFAULT_CONFIG) -> int:
    """``ceil(drive_min × BUFFER_FACTOR) + TRANSITION_MIN[pace]``."""
    if type(drive_min) is not int or drive_min < 0:
        raise ValueError("drive_min must be a non-negative integer.")
    buffered = -(-drive_min * config.buffer_factor_percent // 100)
    return buffered + config.transition_min(pace)


@dataclass(frozen=True, slots=True)
class RawLeg:
    """A routing value before buffering: what ``RoutingService.matrix()`` returns per pair
    (raw drive minutes rounded up, metres, ``route_exists`` and source)."""

    drive_min: int | None
    distance_m: int | None
    route_exists: bool
    source: LegSource


def build_matrix(
    raw: Sequence[Sequence[RawLeg]], pace: Pace, config: PlannerConfig = DEFAULT_CONFIG
) -> tuple[tuple[MatrixCell, ...], ...]:
    """Square raw matrix (index 0 = start) → planner matrix with buffered travel minutes.

    Diagonal cells are ignored and become zero-length legs.
    """
    size = len(raw)
    rows: list[tuple[MatrixCell, ...]] = []
    for i, row in enumerate(raw):
        if len(row) != size:
            raise ValueError("The raw matrix must be square.")
        cells: list[MatrixCell] = []
        for j, leg in enumerate(row):
            source = LegSource(leg.source)
            if i == j:
                cells.append(MatrixCell(0, 0, 0, True, source))
            elif not leg.route_exists:
                cells.append(MatrixCell(None, None, None, False, source))
            else:
                if leg.drive_min is None or leg.distance_m is None:
                    raise ValueError("A leg with a route needs drive minutes and distance.")
                travel = buffered_travel_minutes(leg.drive_min, pace, config)
                cells.append(MatrixCell(travel, leg.drive_min, leg.distance_m, True, source))
        rows.append(tuple(cells))
    return tuple(rows)
