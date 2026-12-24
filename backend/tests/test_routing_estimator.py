"""Fallback estimator and routing value types (ITINERARY_ENGINE §5.3; TECHNICAL_DESIGN §B10).

Estimates are straight-line figures, always labelled ``ESTIMATED``; they are not road routes.
"""

from __future__ import annotations

import math

import pytest

from app.planner import DEFAULT_CONFIG
from app.routing import (
    DEFAULT_PARAMS,
    MAX_ROUTING_POINTS,
    EngineStatus,
    EstimatorParams,
    GeoPoint,
    Leg,
    LegSource,
    RoutingMatrix,
    estimate_leg,
    estimate_matrix,
    haversine_km,
)

# Synthetic points 0.1° of latitude apart (≈ 11.12 km); not real destinations.
A = GeoPoint(10.0, 76.0)
B = GeoPoint(10.1, 76.0)


def test_haversine_of_a_tenth_of_a_degree_of_latitude() -> None:
    assert haversine_km(A, B) == pytest.approx(11.1195, abs=1e-3)
    assert haversine_km(A, A) == 0


def test_estimated_leg_rounds_minutes_up_and_metres_half_up() -> None:
    leg = estimate_leg(A, B)
    road_km = haversine_km(A, B) * 1.4  # ≈ 15.567 km
    assert leg.drive_minutes == math.ceil(road_km / 35 * 60) == 27  # 26.69 → 27
    assert leg.distance_meters == round(road_km * 1000) == 15567
    assert leg.route_exists and leg.source is LegSource.ESTIMATED


def test_zero_length_leg() -> None:
    assert estimate_leg(A, A) == Leg(0, 0, True, LegSource.ESTIMATED)


def test_parameters_change_the_estimate() -> None:
    slower = estimate_leg(A, B, EstimatorParams(circuity_percent=200, avg_speed_kmh=20))
    assert slower.drive_minutes == math.ceil(haversine_km(A, B) * 2 / 20 * 60)


def test_estimator_defaults_match_the_planner_configuration() -> None:
    assert DEFAULT_PARAMS.circuity_percent == DEFAULT_CONFIG.estimator_circuity_percent
    assert DEFAULT_PARAMS.avg_speed_kmh == DEFAULT_CONFIG.estimator_avg_speed_kmh


def test_matrix_of_all_pairs() -> None:
    legs = estimate_matrix([A, B, GeoPoint(10.0, 76.1)])
    assert legs[0][0] is None and legs[1][1] is None
    assert legs[0][1] == estimate_leg(A, B) and legs[1][0] == estimate_leg(B, A)
    assert all(legs[i][j] is not None for i in range(3) for j in range(3) if i != j)


def test_matrix_of_selected_pairs_only() -> None:
    legs = estimate_matrix([A, B, GeoPoint(10.0, 76.1)], pairs=[(0, 2), (2, 1)])
    requested = [(i, j) for i in range(3) for j in range(3) if legs[i][j] is not None]
    assert requested == [(0, 2), (2, 1)]


@pytest.mark.parametrize("count", [1, MAX_ROUTING_POINTS + 1])
def test_matrix_point_count_is_limited(count: int) -> None:
    with pytest.raises(ValueError, match="2–21 points"):
        estimate_matrix([A] * count)


def test_matrix_accepts_twenty_one_points() -> None:
    assert len(estimate_matrix([A] * MAX_ROUTING_POINTS)) == MAX_ROUTING_POINTS


@pytest.mark.parametrize("pair", [(0, 0), (0, 5), (-1, 1)])
def test_matrix_rejects_bad_pairs(pair: tuple[int, int]) -> None:
    with pytest.raises(ValueError, match="distinct indices"):
        estimate_matrix([A, B], pairs=[pair])


@pytest.mark.parametrize(
    "coordinates", [(math.nan, 76.0), (10.0, math.inf), (91.0, 76.0), (10.0, -181.0), (True, 76.0), ("10", 76.0)]
)
def test_points_must_be_valid_coordinates(coordinates) -> None:
    with pytest.raises(ValueError):
        GeoPoint(*coordinates)


@pytest.mark.parametrize("params", [(0, 35), (140, 0), (1.4, 35)])
def test_estimator_parameters_are_positive_integers(params) -> None:
    with pytest.raises(ValueError):
        EstimatorParams(*params)


def test_leg_rejects_the_legacy_routes_api_source() -> None:
    with pytest.raises(ValueError, match="never ROUTES_API"):
        Leg(10, 100, True, "ROUTES_API")  # type: ignore[arg-type]


def test_leg_value_rules() -> None:
    assert Leg(None, None, False, LegSource.OSRM).route_exists is False
    with pytest.raises(ValueError, match="Only OSRM"):
        Leg(None, None, False, LegSource.ESTIMATED)
    with pytest.raises(ValueError, match="no values"):
        Leg(5, None, False, LegSource.OSRM)
    with pytest.raises(ValueError, match="non-negative integer"):
        Leg(-1, 10, True, LegSource.OSRM)
    with pytest.raises(ValueError, match="non-negative integer"):
        Leg(1.5, 10, True, LegSource.ESTIMATED)  # type: ignore[arg-type]


def test_routing_matrix_carries_engine_status_and_version() -> None:
    estimated = RoutingMatrix(estimate_matrix([A, B]), EngineStatus.DISABLED)
    assert estimated.data_version is None
    assert {status.value for status in EngineStatus} == {"OK", "DISABLED", "UNAVAILABLE", "FAILED"}
