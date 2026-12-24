"""Fallback travel-time estimator (ITINERARY_ENGINE §5.3; TECHNICAL_DESIGN ADR-014).

``drive_min = ceil(haversine_km × CIRCUITY / AVG_SPEED_KMH × 60)`` and
``distance_m = round_half_up(haversine_km × CIRCUITY × 1000)``; ``route_exists`` is assumed
true and every leg is ``ESTIMATED``. These are straight-line estimates, not road routes: they
know nothing of the road network, traffic or ferries, and can badly underestimate trips around
water or up ghat roads. Callers must keep them labelled as estimates.

Floats are used only here; results are integers before they reach the planner (§7.4).
"""

from __future__ import annotations

import math
from collections.abc import Sequence
from dataclasses import dataclass

from app.routing.types import MAX_ROUTING_POINTS, GeoPoint, Leg, LegSource

EARTH_RADIUS_KM = 6371.0


@dataclass(frozen=True, slots=True)
class EstimatorParams:
    """Defaults match ``PlannerConfig`` (circuity 1.4, 35 km/h); calibration is Phase 1.6."""

    circuity_percent: int = 140
    avg_speed_kmh: int = 35

    def __post_init__(self) -> None:
        for value in (self.circuity_percent, self.avg_speed_kmh):
            if type(value) is not int or value < 1:
                raise ValueError("Estimator parameters are positive integers.")


DEFAULT_PARAMS = EstimatorParams()


def haversine_km(a: GeoPoint, b: GeoPoint) -> float:
    phi1, phi2 = math.radians(a.latitude), math.radians(b.latitude)
    d_phi = phi2 - phi1
    d_lambda = math.radians(b.longitude - a.longitude)
    h = math.sin(d_phi / 2) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(d_lambda / 2) ** 2
    return 2 * EARTH_RADIUS_KM * math.asin(min(1.0, math.sqrt(h)))


def estimate_leg(a: GeoPoint, b: GeoPoint, params: EstimatorParams = DEFAULT_PARAMS) -> Leg:
    road_km = haversine_km(a, b) * params.circuity_percent / 100
    drive_minutes = math.ceil(road_km / params.avg_speed_kmh * 60)
    distance_meters = math.floor(road_km * 1000 + 0.5)
    return Leg(drive_minutes, distance_meters, True, LegSource.ESTIMATED)


def estimate_matrix(
    points: Sequence[GeoPoint],
    params: EstimatorParams = DEFAULT_PARAMS,
    pairs: Sequence[tuple[int, int]] | None = None,
) -> tuple[tuple[Leg | None, ...], ...]:
    """Estimated legs among 2–21 points, all ordered pairs or only ``pairs``.

    The diagonal and unrequested pairs are ``None``, as in ``RoutingMatrix.legs``.
    """
    count = len(points)
    if not 2 <= count <= MAX_ROUTING_POINTS:
        raise ValueError(f"A routing request has 2–{MAX_ROUTING_POINTS} points.")
    if pairs is None:
        wanted = [(i, j) for i in range(count) for j in range(count) if i != j]
    else:
        wanted = []
        for i, j in pairs:
            if not (0 <= i < count and 0 <= j < count) or i == j:
                raise ValueError("Pairs are distinct indices into points.")
            wanted.append((i, j))
    legs: list[list[Leg | None]] = [[None] * count for _ in range(count)]
    for i, j in wanted:
        legs[i][j] = estimate_leg(points[i], points[j], params)
    return tuple(tuple(row) for row in legs)
