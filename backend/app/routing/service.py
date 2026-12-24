"""``RoutingService.matrix()``: the routing boundary used by the itinerary service
(TECHNICAL_DESIGN §A3.2, §A6; ITINERARY_ENGINE §5.3, §7.5).

Until Phase 6 delivers the OSRM client, the service is **estimator-only**: every leg is a
straight-line estimate (``LegSource.ESTIMATED``) and the engine status is ``DISABLED``.
Estimates are never road-route durations. Phase 6 adds the OSRM path behind the same method
and result type, so callers do not change.
"""

from __future__ import annotations

from collections.abc import Sequence
from typing import Protocol

from app.routing.estimator import EstimatorParams, estimate_matrix
from app.routing.types import EngineStatus, GeoPoint, RoutingMatrix


class MatrixProvider(Protocol):
    """What the itinerary service needs from routing (mockable in tests)."""

    @property
    def road_routing_available(self) -> bool:
        """True only when road routing (OSRM) can answer; estimator-only services say False.

        Stored ``ESTIMATED`` legs are re-requested on edits only when this is True
        (ITINERARY_ENGINE §7.5 step 2)."""
        ...

    def matrix(
        self, points: Sequence[GeoPoint], pairs: Sequence[tuple[int, int]] | None = None
    ) -> RoutingMatrix:
        """Legs among 2–21 points: all ordered pairs, or only ``pairs``."""
        ...


class RoutingService:
    """Estimator-only routing service (Phase 7). Phase 6 adds OSRM behind this interface."""

    def __init__(self, params: EstimatorParams) -> None:
        self._params = params

    @property
    def road_routing_available(self) -> bool:
        return False

    def matrix(
        self, points: Sequence[GeoPoint], pairs: Sequence[tuple[int, int]] | None = None
    ) -> RoutingMatrix:
        legs = estimate_matrix(points, self._params, pairs)
        return RoutingMatrix(legs, EngineStatus.DISABLED)
