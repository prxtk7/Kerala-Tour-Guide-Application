"""Routing package (TECHNICAL_DESIGN §A3.3).

Value types, the fallback estimator and the estimator-only ``RoutingService`` (Phase 7).
The OSRM client is Phase 6 ("Phase 1.5") and is blocked until spikes S1 and S2 pass; until
then every travel time is an ``ESTIMATED`` straight-line estimate, never a road-route duration.
"""

from app.routing.estimator import DEFAULT_PARAMS, EstimatorParams, estimate_leg, estimate_matrix, haversine_km
from app.routing.service import MatrixProvider, RoutingService
from app.routing.types import MAX_ROUTING_POINTS, EngineStatus, GeoPoint, Leg, LegSource, RoutingMatrix

__all__ = [
    "DEFAULT_PARAMS",
    "MAX_ROUTING_POINTS",
    "EngineStatus",
    "EstimatorParams",
    "GeoPoint",
    "Leg",
    "LegSource",
    "MatrixProvider",
    "RoutingMatrix",
    "RoutingService",
    "estimate_leg",
    "estimate_matrix",
    "haversine_km",
]
