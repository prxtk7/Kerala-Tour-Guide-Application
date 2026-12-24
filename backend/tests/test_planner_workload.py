"""regret2-lns-1.1: pace-aware daily workload term (ITINERARY_ENGINE §7.8). Synthetic data only.

Scenario coordinates are synthetic points around (10.0, 76.3); every travel time comes from the
straight-line estimator (``ESTIMATED``), never from a measured road duration. The scenarios are
the calibration scenarios A–H of §7.8; assertions check behaviour (who shares a day, which days
are used, workload against the comfortable target), not incidental orderings.
"""

from __future__ import annotations

import dataclasses
import math
import os
import subprocess
import sys
import time
from pathlib import Path

import pytest

from app.planner import (
    DEFAULT_CONFIG,
    LNS_1_0_CONFIG,
    DayWindow,
    HoursStatus,
    LegSource,
    Pace,
    PlanRequest,
    PlanResult,
    Priority,
    RawLeg,
    StopInput,
    TripStyle,
    UnscheduledReason,
    build_matrix,
    plan,
    result_to_json,
    schedule,
    visit_minutes,
)
from app.planner import optimiser as optimiser_module
from app.planner import scheduler as scheduler_module
from app.planner.config import LEGACY_CONFIG
from app.planner.optimiser import _lns_search, _Search
from app.planner.precheck import precheck
from app.planner.scheduler import Instance, overload_cost, simulate_day
from app.routing import GeoPoint, estimate_matrix
from tests.planner_support import (
    brute_force,
    corpus,
    days,
    generate_instance,
    hours,
    objective,
    reference_overload,
    request_to_json,
    stop,
    uniform_matrix,
)
from tests.test_planner_determinism import busy_instance

BASE = TripStyle.BASE_CAMP
TOURING = TripStyle.TOURING
STYLES = [BASE, TOURING]
BACKEND = Path(__file__).resolve().parents[1]

# --------------------------------------------------------------------------- helpers

CENTRE = (10.0, 76.3)
KM_LAT = 111.0
KM_LON = 111.32 * math.cos(math.radians(10.0))
ALL_WEEK = ((),) * 7


def _point(north_km: float, east_km: float) -> GeoPoint:
    return GeoPoint(round(CENTRE[0] + north_km / KM_LAT, 5), round(CENTRE[1] + east_km / KM_LON, 5))


def scenario(
    points_km, visits, pace, day_count, start, end, style, *, hours_by_stop=None
) -> PlanRequest:
    """Synthetic destinations at (north, east) km from the start; estimator travel times."""
    points = [GeoPoint(*CENTRE)] + [_point(*p) for p in points_km]
    raw = [
        [
            RawLeg(0, 0, True, LegSource.ESTIMATED)
            if leg is None
            else RawLeg(leg.drive_minutes, leg.distance_meters, True, leg.source)
            for leg in row
        ]
        for row in estimate_matrix(points)
    ]
    stops = []
    for k, base_visit in enumerate(visits):
        status, weekly = (HoursStatus.ALWAYS_OPEN, ALL_WEEK)
        if hours_by_stop is not None and hours_by_stop[k] is not None:
            status, weekly = hours_by_stop[k]
        stops.append(
            StopInput(chr(65 + k), 100 + k, Priority.NORMAL, visit_minutes(base_visit, pace), False, status, weekly)
        )
    windows = tuple(DayWindow(d + 1, d % 7 + 1, start, end) for d in range(day_count))
    return PlanRequest(windows, tuple(stops), build_matrix(raw, pace), style, None, pace)


def layout(result: PlanResult) -> list[str]:
    return ["".join(s.stop_key for s in day.stops) for day in result.days]


def loads(result: PlanResult) -> list[int]:
    return [day.finish_min - day.departure_min if day.stops else 0 for day in result.days]


def overload(result: PlanResult, target: int) -> int:
    return sum(max(0, load - target) for load in loads(result))


def level4(result: PlanResult, request: PlanRequest, config=DEFAULT_CONFIG) -> int:
    """Objective level 4 of a result under ``config``'s objective (§7.8)."""
    inst = Instance(request, config)
    return result.metrics.travel_min + sum(reference_overload(inst, load) for load in loads(result))


def full_key(result: PlanResult, request: PlanRequest, config=DEFAULT_CONFIG) -> tuple:
    m = result.metrics
    tiebreak = tuple(
        (day.day_number, s.sequence, s.destination_id) for day in result.days for s in day.stops
    )
    return (-m.scheduled_high, -m.scheduled_normal, m.outside_listed_hours, level4(result, request, config), m.wait_min, tiebreak)


def scheduled(result: PlanResult) -> int:
    return result.metrics.scheduled_high + result.metrics.scheduled_normal


def days_used(result: PlanResult) -> int:
    return sum(1 for day in result.days if day.stops)


def verified(open_min: int, close_min: int, closed_weekdays=()) -> tuple:
    return (
        HoursStatus.VERIFIED,
        tuple(() if w in closed_weekdays else ((open_min, close_min),) for w in range(1, 8)),
    )


def search_for(request: PlanRequest, config=DEFAULT_CONFIG) -> tuple[_Search, list[int]]:
    inst = Instance(request, config)
    search = _Search(inst, config, None)
    reasons = precheck(inst, search.round_trip_fits, exclude_too_far=False)
    eligible = sorted((i for i in range(1, inst.n + 1) if i not in reasons), key=lambda i: inst.keys[i])
    return search, eligible


RELAXED_TARGET = DEFAULT_CONFIG.workload_target_min_relaxed
MODERATE_TARGET = DEFAULT_CONFIG.workload_target_min_moderate

# Calibration scenarios (§7.8). Points are (north_km, east_km) from the start.
A = dict(points_km=[(12, 0), (15, 5), (10, -8), (18, -3)], visits=[90, 120, 60, 90], pace=Pace.RELAXED,
         day_count=4, start=480, end=1380)
B = dict(points_km=[(30, 0), (32, 2), (29, 3), (-25, 1), (-27, -2)], visits=[120, 90, 60, 120, 90],
         pace=Pace.MODERATE, day_count=4, start=480, end=1200)
C = dict(points_km=[(8, 0), (10, 4), (12, -2)], visits=[60, 90, 45], pace=Pace.RELAXED, day_count=5,
         start=480, end=1380)
D = dict(points_km=[(6, 0), (6.5, 1), (7, 0.5), (6, 1.5)], visits=[90, 90, 60, 120], pace=Pace.MODERATE,
         day_count=2, start=480, end=1200)
E = dict(points_km=[(80, 0), (-70, 5), (5, 60), (60, 60)], visits=[120, 120, 120, 120], pace=Pace.MODERATE,
         day_count=4, start=420, end=1320)
F = dict(points_km=[(15, 0), (20, 5), (18, -6), (25, 2)], visits=[240, 180, 240, 120], pace=Pace.MODERATE,
         day_count=3, start=480, end=1200,
         hours_by_stop=[verified(570, 1020), verified(570, 1020), verified(570, 1020, closed_weekdays=(2,)),
                        verified(570, 1020)])
G = dict(points_km=[(60, 0), (61, 1.5), (59.5, 2)], visits=[120, 120, 120], pace=Pace.MODERATE, day_count=2,
         start=360, end=1380)
H = dict(points_km=[(5, 0), (5, 3), (2, 5), (7, 3)], visits=[120, 120, 90, 90], pace=Pace.RELAXED,
         day_count=3, start=480, end=1320)


def both(spec: dict, style: TripStyle) -> tuple[PlanRequest, PlanResult, PlanResult]:
    request = scenario(style=style, **spec)
    return request, plan(request, LNS_1_0_CONFIG), plan(request, DEFAULT_CONFIG)


# --------------------------------------------------------------------------- daily workload (Scheduler)


def test_base_camp_workload_includes_the_return_leg():
    request = PlanRequest(days(1), (stop("a", 1), stop("b", 2)), uniform_matrix(3, 30), BASE, None, Pace.MODERATE)
    inst = Instance(request, DEFAULT_CONFIG)
    feasible, travel, wait, outside, workload = simulate_day(inst, 0, 0, (1, 2))
    assert (feasible, travel, wait, outside) == (True, 90, 0, 0)
    assert workload == 30 + 60 + 30 + 60 + 30  # out, a, a→b, b, back to start


def test_touring_workload_ends_at_the_last_stop():
    request = PlanRequest(days(1), (stop("a", 1), stop("b", 2)), uniform_matrix(3, 30), TOURING, None, Pace.MODERATE)
    inst = Instance(request, DEFAULT_CONFIG)
    assert simulate_day(inst, 0, 0, (1, 2)) == (True, 60, 0, 0, 30 + 60 + 30 + 60)


def test_touring_workload_of_a_later_day_starts_at_the_previous_last_stop():
    request = PlanRequest(days(2), (stop("a", 1), stop("b", 2)), uniform_matrix(3, 30, overrides={(1, 2): 45}),
                          TOURING, None, Pace.MODERATE)
    inst = Instance(request, DEFAULT_CONFIG)
    # Day 2 starts at stop a (H-6): leg a → b is 45 minutes.
    assert simulate_day(inst, 1, 1, (2,)) == (True, 45, 0, 0, 45 + 60)


def test_workload_counts_waiting_but_not_a_delayed_departure():
    later = stop("b", 2, status=HoursStatus.VERIFIED, weekly=hours((630, 1000)))
    first = stop("c", 3, status=HoursStatus.VERIFIED, weekly=hours((600, 1000)))
    request = PlanRequest(days(1), (stop("a", 1), later, first), uniform_matrix(4, 30), BASE, None, Pace.MODERATE)
    inst = Instance(request, DEFAULT_CONFIG)
    # a: 480 → 510–570; b: arrive 600, wait 30, 630–690; back 720.
    assert simulate_day(inst, 0, 0, (1, 2)) == (True, 90, 30, 0, 720 - 480)
    # A first stop that opens late delays the departure (H-5): no wait, no extra workload.
    assert simulate_day(inst, 0, 0, (3,)) == (True, 60, 0, 0, 30 + 60 + 30)


def test_empty_day_has_no_workload_and_no_cost():
    request = PlanRequest(days(2), (stop("a", 1),), uniform_matrix(2, 30), BASE, None, Pace.RELAXED)
    inst = Instance(request, DEFAULT_CONFIG)
    assert simulate_day(inst, 1, 0, ()) == (True, 0, 0, 0, 0)
    assert overload_cost(inst, 0) == 0


def test_overload_cost_is_weighted_and_rounded_down_per_day():
    request = PlanRequest(days(1), (stop("a", 1),), uniform_matrix(2, 30), BASE, None, Pace.RELAXED)
    inst = Instance(request, DEFAULT_CONFIG)
    assert (inst.workload_target, inst.overload_weight) == (360, 150)
    assert [overload_cost(inst, m) for m in (0, 359, 360, 361, 362, 400)] == [0, 0, 0, 1, 3, 60]


@pytest.mark.parametrize(("pace", "target"), [(Pace.RELAXED, 360), (Pace.MODERATE, 480), (Pace.PACKED, 600)])
def test_each_pace_has_its_comfortable_target(pace: Pace, target: int):
    request = PlanRequest(days(1), (stop("a", 1),), uniform_matrix(2, 30), BASE, None, pace)
    inst = Instance(request, DEFAULT_CONFIG)
    assert inst.workload_target == target
    assert overload_cost(inst, target) == 0 and overload_cost(inst, target + 10) == 15


@pytest.mark.parametrize("config", [LNS_1_0_CONFIG, LEGACY_CONFIG], ids=["lns-1.0", "legacy"])
def test_earlier_algorithms_have_no_workload_term(config):
    request = PlanRequest(days(1), (stop("a", 1),), uniform_matrix(2, 30), BASE, None, Pace.RELAXED)
    inst = Instance(request, config)
    assert inst.overload_weight == 0 and overload_cost(inst, 1000) == 0


def test_a_request_without_a_pace_has_no_workload_term():
    request = PlanRequest(days(1), (stop("a", 1),), uniform_matrix(2, 30), BASE)
    inst = Instance(request, DEFAULT_CONFIG)
    assert inst.overload_weight == 0 and overload_cost(inst, 1000) == 0


# --------------------------------------------------------------------------- objective


def test_level_four_is_travel_plus_weighted_overload():
    """Hand-calculated: 4 stops × 120 min, 60-minute legs, one RELAXED day 06:00–23:00:
    workload 5 × 60 + 4 × 120 = 780; overload 420; cost 420 × 1.5 = 630; level 4 = 300 + 630."""
    stops = tuple(stop(k, i + 1, visit=120) for i, k in enumerate("abcd"))
    request = PlanRequest(days(1, 360, 1380), stops, uniform_matrix(5, 60), BASE, None, Pace.RELAXED)
    search, _ = search_for(request)
    one_day = ((1, 2, 3, 4),)
    assert search.evaluate(one_day) == (0, -4, 0, 300 + 630, 0)
    assert objective(search.inst, one_day) == (0, -4, 0, 930, 0)
    legacy, _ = search_for(request, LNS_1_0_CONFIG)
    assert legacy.evaluate(one_day) == (0, -4, 0, 300, 0)


def test_scheduled_count_always_beats_workload():
    """Comfortable targets are soft: with one RELAXED day every stop is still scheduled, far
    above the target, and no new unscheduled reason appears."""
    stops = tuple(stop(k, i + 1, visit=150) for i, k in enumerate("abcd"))
    request = PlanRequest(days(1, 480, 1380), stops, uniform_matrix(5, 30), BASE, None, Pace.RELAXED)
    result = plan(request)
    assert scheduled(result) == 4 and result.unscheduled == ()
    assert loads(result) == [4 * 150 + 5 * 30]


def test_a_high_stop_is_never_dropped_to_relieve_a_day():
    high = stop("h", 1, visit=300, priority=Priority.HIGH)
    request = PlanRequest(days(1, 480, 1380), (high, stop("n", 2, visit=300)), uniform_matrix(3, 30), BASE,
                          None, Pace.RELAXED)
    result = plan(request)
    assert scheduled(result) == 2 and result.unscheduled == ()


def test_insufficient_time_is_still_the_reason_when_the_window_is_full():
    stops = tuple(stop(k, i + 1, visit=200) for i, k in enumerate("abc"))
    request = PlanRequest(days(1, 480, 1080), stops, uniform_matrix(4, 30), BASE, None, Pace.RELAXED)
    for config in (DEFAULT_CONFIG, LNS_1_0_CONFIG):
        result = plan(request, config)
        assert [u.reason for u in result.unscheduled] == [UnscheduledReason.INSUFFICIENT_TIME]


# --------------------------------------------------------------------------- scenarios A–H


@pytest.mark.parametrize("style", STYLES)
def test_a_four_destinations_four_relaxed_days_are_spread(style: TripStyle):
    request, old, new = both(A, style)
    assert days_used(old) == 1  # the reported behaviour: everything on day 1
    assert scheduled(new) == 4 and new.unscheduled == ()
    assert days_used(new) >= 2
    assert max(loads(new)) <= RELAXED_TARGET + 10
    assert overload(new, RELAXED_TARGET) < overload(old, RELAXED_TARGET)
    # The trade is never worse than regret2-lns-1.0's plan under the new objective.
    assert level4(new, request) <= level4(old, request)


@pytest.mark.parametrize("style", STYLES)
def test_b_five_destinations_four_days_keep_clusters_together(style: TripStyle):
    request, old, new = both(B, style)
    north, south = set("ABC"), set("DE")
    assert scheduled(new) == 5
    for keys in layout(new):
        assert set(keys) <= north or set(keys) <= south, layout(new)
    assert max(loads(new)) <= max(loads(old))
    assert level4(new, request) <= level4(old, request)


@pytest.mark.parametrize("style", STYLES)
def test_c_three_destinations_five_days_leave_free_days(style: TripStyle):
    request, _, new = both(C, style)
    assert scheduled(new) == 3 and new.unscheduled == ()
    assert sum(len(day.stops) for day in new.days) == 3  # nothing invented
    assert days_used(new) <= 2
    free = [day for day in new.days if not day.stops]
    assert len(free) >= 3
    assert all(day.issues == () and day.departure_min is None for day in free)
    assert max(loads(new)) <= RELAXED_TARGET


@pytest.mark.parametrize("style", STYLES)
def test_d_four_close_destinations_share_a_moderate_day(style: TripStyle):
    """Close destinations whose day fits the comfortable target stay together."""
    _, old, new = both(D, style)
    assert days_used(new) == 1 and layout(new) == layout(old)


@pytest.mark.parametrize("style", STYLES)
def test_d_four_close_destinations_split_into_two_relaxed_days(style: TripStyle):
    request, old, new = both(dict(D, pace=Pace.RELAXED), style)
    assert days_used(old) == 1
    assert days_used(new) == 2 and all(len(keys) == 2 for keys in layout(new))
    assert overload(new, RELAXED_TARGET) <= 10
    assert new.metrics.travel_min - old.metrics.travel_min <= 60  # a short extra round trip


def test_e_four_distant_destinations_take_one_day_each_in_base_camp():
    request, old, new = both(E, BASE)
    assert max(loads(old)) > 800  # regret2-lns-1.0 builds a 14-hour day and leaves day 4 empty
    assert days_used(new) == 4 and all(len(keys) == 1 for keys in layout(new))
    assert max(loads(new)) < max(loads(old))
    assert level4(new, request) <= level4(old, request)


def test_e_four_distant_destinations_take_one_day_each_when_touring():
    _, _, new = both(E, TOURING)
    assert days_used(new) == 4 and overload(new, MODERATE_TARGET) == 0


@pytest.mark.parametrize("style", STYLES)
def test_f_long_visits_respect_restrictive_hours(style: TripStyle):
    request, old, new = both(F, style)
    assert scheduled(new) == scheduled(old) == 4
    assert new.feasibility_status == old.feasibility_status
    closed_on_tuesday = [day for day in new.days if any(s.stop_key == "C" for s in day.stops)]
    assert closed_on_tuesday and closed_on_tuesday[0].day_number != 2  # day 2 is a Tuesday
    for day in new.days:
        for s in day.stops:
            assert 570 <= s.visit_start_min and s.departure_min <= 1020


def test_g_geography_outweighs_workload_for_a_distant_cluster():
    """Splitting the far cluster would remove 134 over-target minutes but add 346 minutes of
    driving (more than 1.5 per minute removed): the stops stay together."""
    _, old, new = both(G, BASE)
    assert layout(new) == layout(old) and days_used(new) == 1
    assert overload(new, MODERATE_TARGET) > 0  # accepted, not a reason to unschedule


def test_g_touring_splits_the_cluster_because_it_costs_no_driving():
    _, old, new = both(G, TOURING)
    assert new.metrics.travel_min == old.metrics.travel_min
    assert days_used(new) == 2 and overload(new, MODERATE_TARGET) == 0


def test_h_small_extra_travel_buys_a_much_lighter_itinerary():
    request, old, new = both(H, BASE)
    assert days_used(old) == 1 and max(loads(old)) > 650
    assert days_used(new) == 2
    assert new.metrics.travel_min - old.metrics.travel_min <= 60
    assert overload(old, RELAXED_TARGET) - overload(new, RELAXED_TARGET) >= 300


def test_pace_changes_how_many_days_are_used():
    """Same places, base camp: a relaxed traveller gets more, lighter days than a packed one."""
    used = {pace: days_used(plan(scenario(style=BASE, **dict(A, pace=pace)))) for pace in Pace}
    assert used[Pace.RELAXED] >= used[Pace.MODERATE] >= used[Pace.PACKED]
    assert used[Pace.RELAXED] > used[Pace.PACKED]


# --------------------------------------------------------------------------- compatibility


PACED = list(corpus(with_pace=True))
UNPACED = dict(corpus())


@pytest.mark.parametrize("config", [LNS_1_0_CONFIG, LEGACY_CONFIG], ids=["lns-1.0", "legacy"])
def test_earlier_algorithms_ignore_the_pace(config):
    for seed, request in PACED[::4]:
        assert result_to_json(plan(request, config)) == result_to_json(plan(UNPACED[seed], config)), seed


def test_without_a_pace_lns_1_1_plans_exactly_like_lns_1_0():
    for seed, request in list(UNPACED.items())[::4]:
        new, old = plan(request, DEFAULT_CONFIG), plan(request, LNS_1_0_CONFIG)
        assert dataclasses.replace(new, algorithm_version=old.algorithm_version) == old, seed


def test_schedule_edits_are_retimed_identically():
    """Edits run only the Scheduler (§7.5); the workload term changes no time or issue."""
    for seed, request in PACED[::8]:
        result = plan(request, LNS_1_0_CONFIG)
        assignment = [[s.stop_key for s in day.stops] for day in result.days]
        assert schedule(request, assignment, DEFAULT_CONFIG) == schedule(request, assignment, LNS_1_0_CONFIG), seed


def test_unscheduled_reasons_are_unchanged_on_the_corpus():
    """No new reason: a stop unscheduled by both algorithms keeps the same reason, and every
    TOO_FAR_FOR_DAY really fails its round trip on every available day."""
    for seed, request in PACED:
        old = {u.stop_key: u.reason for u in plan(request, LNS_1_0_CONFIG).unscheduled}
        new_result = plan(request, DEFAULT_CONFIG)
        new = {u.stop_key: u.reason for u in new_result.unscheduled}
        assert set(new.values()) <= set(UnscheduledReason)
        for key in old.keys() & new.keys():
            assert new[key] is old[key], (seed, key)
        inst = Instance(request, DEFAULT_CONFIG)
        index = {k: i for i, k in enumerate(inst.keys) if i}
        for key, reason in new.items():
            if reason is UnscheduledReason.TOO_FAR_FOR_DAY:
                assert not any(simulate_day(inst, d, 0, (index[key],))[0] for d in inst.available_days)


def test_never_fewer_high_then_normal_stops_than_lns_1_0_on_the_invariant_corpus():
    """§7.8 safeguard guarantee, in priority order: never fewer HIGH stops than regret2-lns-1.0,
    and with equal HIGH stops never fewer NORMAL stops. (high, high + normal) compared
    lexicographically is exactly that order. It does not promise an equal or larger total: more
    HIGH stops may legitimately come with fewer stops overall."""
    for seed, request in PACED:
        new, old = plan(request, DEFAULT_CONFIG).metrics, plan(request, LNS_1_0_CONFIG).metrics
        assert (new.scheduled_high, new.scheduled_high + new.scheduled_normal) >= (
            old.scheduled_high,
            old.scheduled_high + old.scheduled_normal,
        ), seed


# --------------------------------------------------------------------------- search properties with the term active


@pytest.mark.parametrize("seed", [1, 4, 9, 1001, 1002, 1005])
def test_cached_regret_insertion_equals_uncached_construction(seed: int):
    """Overload costs are per day, so BASE_CAMP days stay independent and cached insertion
    remains exact."""
    if seed < 1000:
        request = generate_instance(seed, with_pace=True)
    else:
        request = generate_instance(seed, n=20, day_count=14, with_pace=True)
    uncached, eligible = search_for(request)
    expected = uncached.construct(eligible)
    cached, _ = search_for(request)
    assert cached.regret_insert(tuple(() for _ in request.days), eligible)[0] == expected


@pytest.mark.parametrize("seed", [s for s in range(2000, 2060) if generate_instance(s, n=4, day_count=2).trip_style == BASE][:4]
                         + [s for s in range(2000, 2060) if generate_instance(s, n=4, day_count=2).trip_style == TOURING][:2])
def test_exact_repair_from_empty_equals_brute_force(seed: int):
    request = generate_instance(seed, n=4, day_count=2, with_pace=True)
    search, eligible = search_for(request)
    empty = tuple(() for _ in request.days)
    repaired, _ = search._exact_repair(empty, search.evaluate(empty), eligible)
    assert objective(search.inst, repaired) == brute_force(request, DEFAULT_CONFIG)


@pytest.mark.parametrize("seed", [1001, 1007])
def test_more_budget_never_gives_a_worse_workload_aware_search(seed: int):
    """§7.7 property for each search: its path does not depend on the budget and its incumbent
    is never discarded, so a larger budget never gives a worse plan under its objective."""
    request = generate_instance(seed, n=20, day_count=14, with_pace=True)
    keys = []
    for budget in (5_000, 10_000, 20_000, 50_000):
        config = dataclasses.replace(DEFAULT_CONFIG, evaluation_budget=budget)
        search, eligible = search_for(request, config)
        final = _lns_search(search, eligible)
        keys.append((objective(search.inst, final), search._tiebreak(final)))
    assert keys == sorted(keys, reverse=True)


def test_safeguard_reproduces_the_lns_1_0_plan():
    """The safeguard's travel-only search is exactly regret2-lns-1.0 (same plan)."""
    for seed, request in PACED[::7]:
        inst = Instance(request, DEFAULT_CONFIG, workload=False)
        search = _Search(inst, DEFAULT_CONFIG, None)
        reasons = precheck(inst, search.round_trip_fits, exclude_too_far=False)
        eligible = sorted((i for i in range(1, inst.n + 1) if i not in reasons), key=lambda i: inst.keys[i])
        reference = _lns_search(search, eligible)
        expected = plan(request, LNS_1_0_CONFIG)
        assert [[inst.keys[i] for i in seq] for seq in reference] == [[s.stop_key for s in d.stops] for d in expected.days], seed


def test_lns_1_1_is_never_worse_than_lns_1_0_under_its_own_objective():
    """§7.8 safeguard: on the corpus, the returned plan's full objective key is never worse than
    that of the regret2-lns-1.0 plan for the same request (so never fewer HIGH/NORMAL stops)."""
    for seed, request in PACED:
        new, old = plan(request, DEFAULT_CONFIG), plan(request, LNS_1_0_CONFIG)
        assert full_key(new, request) <= full_key(old, request), seed


def test_the_safeguard_recovers_a_destination_the_workload_aware_search_missed():
    """Invariant-corpus seed 12 (TOURING, RELAXED, 8 stops, 3 days): the workload-aware search
    alone converges to 5 stops; regret2-lns-1.0 finds 6. The safeguard keeps 6."""
    request = dict(PACED)[12]
    search, eligible = search_for(request)
    alone = _lns_search(search, eligible)
    assert sum(len(seq) for seq in alone) == 5 and not search.budget_exhausted
    old, new = plan(request, LNS_1_0_CONFIG), plan(request, DEFAULT_CONFIG)
    assert scheduled(old) == scheduled(new) == 6
    assert full_key(new, request) <= full_key(old, request)


@pytest.mark.parametrize("seed", [1001, 1007])
def test_destroy_and_repair_never_returns_a_worse_plan(seed: int):
    request = generate_instance(seed, n=20, day_count=14, with_pace=True)
    search, eligible = search_for(request)
    start, start_key = search.regret_insert(tuple(() for _ in request.days), eligible)
    search.limited = True
    start, start_key = search.improve_until_budget(start, start_key, eligible)
    final = search.destroy_and_repair(start, start_key, eligible)
    assert objective(search.inst, final) <= start_key
    assert search.evaluations <= DEFAULT_CONFIG.evaluation_budget


@pytest.mark.parametrize("budget", [6_000, 12_345])
def test_each_search_stays_within_the_budget(budget: int):
    """With a pace, regret2-lns-1.1 runs the workload-aware search, the travel-only safeguard
    search and, only when that one wins, a continuation; each stops at the budget."""
    request = generate_instance(1003, n=20, day_count=14, with_pace=True)
    config = dataclasses.replace(DEFAULT_CONFIG, evaluation_budget=budget)
    search, eligible = search_for(request, config)
    _lns_search(search, eligible)
    assert search.budget_exhausted and search.evaluations == budget
    result = plan(request, config)
    assert result.metrics.budget_exhausted
    assert 2 * budget <= result.metrics.evaluations_used <= 3 * budget


def test_final_result_matches_the_search_objective():
    """The objective the search optimised equals the reference objective of the returned plan."""
    for seed, request in PACED[::5]:
        result = plan(request)
        search, _ = search_for(request)
        index = {k: i for i, k in enumerate(search.inst.keys) if i}
        final = tuple(tuple(index[s.stop_key] for s in day.stops) for day in result.days)
        key = search.evaluate(final)
        assert key == objective(search.inst, final)
        m = result.metrics
        assert key == (-m.scheduled_high, -m.scheduled_normal, m.outside_listed_hours, level4(result, request), m.wait_min)


# --------------------------------------------------------------------------- determinism and performance


def test_repeat_run_is_identical_with_the_workload_term():
    request = generate_instance(1003, n=20, day_count=14, with_pace=True)
    assert result_to_json(plan(request)) == result_to_json(plan(request))


_CHILD = """
import sys
from app.planner import plan, result_to_json
from tests.planner_support import request_from_dict
import json
print(result_to_json(plan(request_from_dict(json.loads(sys.stdin.read())))))
"""


def test_identical_across_processes_with_different_hash_seeds():
    request = generate_instance(1007, n=20, day_count=14, with_pace=True)
    expected = result_to_json(plan(request))
    payload = request_to_json(request)
    for hash_seed in ("0", "1", "4242", "random"):
        completed = subprocess.run(
            [sys.executable, "-c", _CHILD],
            input=payload,
            capture_output=True,
            text=True,
            cwd=BACKEND,
            env=dict(os.environ, PYTHONHASHSEED=hash_seed),
            timeout=120,
            check=True,
        )
        assert completed.stdout.strip() == expected, hash_seed


def test_slowed_scheduler_does_not_change_the_search_path(monkeypatch: pytest.MonkeyPatch):
    request = generate_instance(1005, n=16, day_count=6, with_pace=True)
    normal = plan(request)
    original = scheduler_module.simulate_day

    def slowed(*args):
        for _ in range(50):
            pass
        return original(*args)

    monkeypatch.setattr(scheduler_module, "simulate_day", slowed)
    assert result_to_json(plan(request)) == result_to_json(normal)


@pytest.mark.parametrize("style", STYLES)
@pytest.mark.parametrize("pace", list(Pace))
def test_nfr008_planner_target_with_the_workload_term(style: TripStyle, pace: Pace):
    request = dataclasses.replace(busy_instance(style), pace=pace)
    started = time.perf_counter()
    result = plan(request)
    elapsed = time.perf_counter() - started
    assert elapsed <= 2.0, f"{style}/{pace}: {elapsed:.2f} s, {result.metrics.evaluations_used} evaluations"
    assert result.unscheduled == ()
    # Workload-aware search + travel-only safeguard (+ continuation only if that one wins).
    assert result.metrics.evaluations_used <= 3 * DEFAULT_CONFIG.evaluation_budget


@pytest.mark.parametrize("style", STYLES)
def test_nfr008_full_evaluation_budget_with_the_workload_term(style: TripStyle):
    request = dataclasses.replace(busy_instance(style), pace=Pace.RELAXED)
    search = _Search(Instance(request, DEFAULT_CONFIG), DEFAULT_CONFIG, None)
    assert search.inst.overload_weight > 0
    started = time.perf_counter()
    current = search.construct(list(range(1, 21)))
    generators = (search._relocate, search._or_opt, search._swap, search._two_opt)
    while search.evaluations < DEFAULT_CONFIG.evaluation_budget:
        for generator in generators:
            for candidate in generator(current, []):
                search.evaluate(candidate)
                if search.evaluations >= DEFAULT_CONFIG.evaluation_budget:
                    break
            if search.evaluations >= DEFAULT_CONFIG.evaluation_budget:
                break
    elapsed = time.perf_counter() - started
    assert elapsed <= 2.0, f"{style}: {elapsed:.2f} s for {search.evaluations} evaluations"


# Generated 20-stop, 14-day paced instances (same generator as the corpus) on which the
# regret2-lns-1.1 search, the regret2-lns-1.0 safeguard search and the regret2-lns-1.1
# continuation all run and all exhaust the default budget: 3 x 50,000 evaluations, the
# largest total possible when construction fits within the budget (§7.8). Found by scanning
# seeds 3000-3119; 3067 was the slowest BASE_CAMP case and 3079 the slowest TOURING case there.
FULL_PATH_SEEDS = {BASE: 3067, TOURING: 3079}


@pytest.mark.parametrize("style", STYLES)
def test_nfr008_complete_three_search_path(style: TripStyle, monkeypatch: pytest.MonkeyPatch):
    """NFR-008 for the worst case of the safeguard: all three searches run at the full default
    budget. Each search is recorded as it returns, so the test proves the path was taken.

    Timing: three identical runs, and every one of them must meet 2 s. The functional checks
    (search path, evaluation count, identical output) are asserted first and separately."""
    request = generate_instance(FULL_PATH_SEEDS[style], n=20, day_count=14, with_pace=True)
    assert request.trip_style == style and request.pace is not None
    budget = DEFAULT_CONFIG.evaluation_budget
    searches: list[tuple[bool, bool, int, bool]] = []
    original = optimiser_module._lns_search

    def recorded(search, eligible, start=None):
        best = original(search, eligible, start)
        searches.append((search.inst.overload_weight > 0, start is not None, search.evaluations, search.budget_exhausted))
        return best

    monkeypatch.setattr(optimiser_module, "_lns_search", recorded)
    timings, outputs = [], set()
    for _ in range(3):
        searches.clear()
        started = time.perf_counter()
        result = plan(request)
        timings.append(time.perf_counter() - started)
        outputs.add(result_to_json(result))
        # 1. workload-aware search, 2. travel-only regret2-lns-1.0 safeguard search,
        # 3. workload-aware continuation from the safeguard plan; each uses its whole budget.
        assert searches == [(True, False, budget, True), (False, False, budget, True), (True, True, budget, True)]
        assert result.metrics.evaluations_used == 3 * budget and result.metrics.budget_exhausted
    assert len(outputs) == 1  # deterministic across the three runs
    runs = [round(t, 3) for t in timings]
    print(f"NFR-008 three-search path {style}: runs {runs} s for {3 * budget} evaluations each")
    assert all(t <= 2.0 for t in timings), f"{style}: runs {runs} s for {3 * budget} evaluations each"


def test_invalid_pace_is_refused():
    from app.planner import InvalidPlanRequest

    request = PlanRequest(days(1), (stop("a", 1),), uniform_matrix(2, 30), BASE, None, "FAST")
    with pytest.raises(InvalidPlanRequest):
        plan(request)
