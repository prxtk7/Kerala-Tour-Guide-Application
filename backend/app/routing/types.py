"""Routing value types: the ``RoutingService.matrix()`` boundary (TECHNICAL_DESIGN §A3.2, §B10).

Phase 5 provides only these types and the fallback estimator. The OSRM client and the routing
service that chooses between OSRM and the estimator are delivered in Phase 6 ("Phase 1.5") and
return the same types, so the planner side does not change when OSRM is added.
"""

from __future__ import annotations

import math
from dataclasses import dataclass
from enum import StrEnum

# One origin + 20 destinations; enforced by the backend independently of OSRM (NFR-009).
MAX_ROUTING_POINTS = 21


class LegSource(StrEnum):
    """Sources new routing results may carry. Legacy ``ROUTES_API`` is deliberately absent."""

    OSRM = "OSRM"
    ESTIMATED = "ESTIMATED"


class EngineStatus(StrEnum):
    """Outcome of the routing call (§A6). Logged by the service, never returned to clients."""

    OK = "OK"
    DISABLED = "DISABLED"
    UNAVAILABLE = "UNAVAILABLE"
    FAILED = "FAILED"


@dataclass(frozen=True, slots=True)
class GeoPoint:
    latitude: float
    longitude: float

    def __post_init__(self) -> None:
        for value in (self.latitude, self.longitude):
            if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
                raise ValueError("Coordinates must be finite numbers.")
        if not -90 <= self.latitude <= 90 or not -180 <= self.longitude <= 180:
            raise ValueError("Coordinates are out of range.")


@dataclass(frozen=True, slots=True)
class Leg:
    """One ordered pair. ``drive_minutes`` is unbuffered and rounded up; ``distance_meters`` is
    rounded half-up. ``route_exists=False`` (no values) can only come from a valid OSRM response."""

    drive_minutes: int | None
    distance_meters: int | None
    route_exists: bool
    source: LegSource

    def __post_init__(self) -> None:
        if not isinstance(self.source, LegSource):
            raise ValueError("A routing leg source is OSRM or ESTIMATED (never ROUTES_API).")
        if self.route_exists:
            for value in (self.drive_minutes, self.distance_meters):
                if type(value) is not int or value < 0:
                    raise ValueError("A leg with a route has non-negative integer values.")
        else:
            if self.drive_minutes is not None or self.distance_meters is not None:
                raise ValueError("A leg without a route has no values.")
            if self.source is not LegSource.OSRM:
                raise ValueError("Only OSRM can report a missing route; estimates assume one exists.")


@dataclass(frozen=True, slots=True)
class RoutingMatrix:
    """Result of ``RoutingService.matrix()``: ``legs[i][j]`` is the leg from point ``i`` to point
    ``j``, or ``None`` on the diagonal and for pairs that were not requested.
    ``data_version`` is set only when OSRM answered (engine status ``OK``)."""

    legs: tuple[tuple[Leg | None, ...], ...]
    engine_status: EngineStatus
    data_version: str | None = None
