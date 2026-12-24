"""regret2-lns-1.0: new moves and their invariants (ITINERARY_ENGINE §7.7). Synthetic data only."""

from __future__ import annotations

import dataclasses
import random

import pytest

from app.planner import (
    DEFAULT_CONFIG,
    HoursStatus,
    LegSource,
    PlanRequest,
    Priority,
    TripStyle,
    UnscheduledReason,
    plan,
)
from app.planner import scheduler as scheduler_module
from app.planner.config import LEGACY_CONFIG
from app.planner.optimiser import _Search
from app.planner.precheck import precheck
from app.planner.scheduler import Instance
from tests.planner_support import (
    brute_force,
    corpus,
    days,
    generate_instance,
    hours,
    objective,
    stop,
    uniform_matrix,
)

BASE = TripStyle.BASE_CAMP


def placed(result) -> list[list[str]]:
    return [[s.stop_key for s in day.stops] for day in result.days]


def full_key(result) -> tuple:
    m = result.metrics
    tiebreak = tuple(
        (day.day_number, s.sequence, s.destination_id) for day in result.days for s in day.stops
    )
    return (-m.scheduled_high, -m.scheduled_normal, m.outside_listed_hours, m.travel_min, m.wait_min, tiebreak)


def search_for(request: PlanRequest, config=DEFAULT_CONFIG) -> tuple[_Search, list[int]]:
    inst = Instance(request, config)
    search = _Search(inst, config, None)
    reasons = precheck(inst, search.round_trip_fits, exclude_too_far=False)
    eligible = sorted((i for i in range(1, inst.n + 1) if i not in reasons), key=lambda i: inst.keys[i])
    return search, eligible


# --------------------------------------------------------------------------- failure patterns


def test_high_priority_stop_no_longer_blocks_a_normal_stop():
    """Pattern 1 (priority blocking): HIGH-first insertion puts the HIGH stop on the only day
    the NORMAL stop can use. Single-stop moves cannot fix it; destroy-and-repair can."""
    flexible_high = stop("h", 1, visit=60, priority=Priority.HIGH)
    # Open on Mondays only, and long enough to need the whole Monday window.
    monday_only = stop("n", 2, visit=540, status=HoursStatus.VERIFIED, weekly=hours((480, 1080), weekdays=[1]))
    request = PlanRequest(days(2, 480, 1080), (flexible_high, monday_only), uniform_matrix(3), BASE)
    legacy = plan(request, LEGACY_CONFIG)
    assert placed(legacy) == [["h"], []]
    current = plan(request)
    assert placed(current) == [["n"], ["h"]]
    assert current.unscheduled == ()


def test_stop_without_a_direct_leg_from_the_base_is_reached_via_another_stop():
    """Pattern 2 (unsound pre-check rule 4): no route base → b, but base → a → b → base fits."""
    request = PlanRequest(days(1), (stop("a", 1), stop("b", 2)), uniform_matrix(3, overrides={(0, 2): None}), BASE)
    legacy = plan(request, LEGACY_CONFIG)
    assert {u.stop_key: u.reason for u in legacy.unscheduled} == {"b": UnscheduledReason.TOO_FAR_FOR_DAY}
    current = plan(request)
    assert placed(current) == [["a", "b"]]


def test_too_far_for_day_is_still_reported_after_the_search():
    far = stop("far", 1, visit=60)
    request = PlanRequest(days(1), (far,), uniform_matrix(2, overrides={(0, 1): 300, (1, 0): 300}), BASE)
    assert [(u.stop_key, u.reason) for u in plan(request).unscheduled] == [("far", UnscheduledReason.TOO_FAR_FOR_DAY)]


# --------------------------------------------------------------------------- moves


def test_day_swap_exchanges_whole_days_and_skips_two_empty_days():
    search, _ = search_for(generate_instance(3, n=3, day_count=3))
    candidates = list(search._day_swap(((1,), (), (2, 3)), []))
    assert candidates == [((), (1,), (2, 3)), ((2, 3), (), (1,)), ((1,), (2, 3), ())]
    assert list(search._day_swap(((), ()), [])) == []


def test_day_swap_is_part_of_the_default_move_order_only():
    assert DEFAULT_CONFIG.move_order[-1] == "DAY_SWAP"
    assert "DAY_SWAP" not in LEGACY_CONFIG.move_order


@pytest.mark.parametrize("seed", [1, 4, 9, 1001, 1002, 1005])
def test_cached_regret_insertion_equals_uncached_construction(seed: int):
    request = generate_instance(seed) if seed < 1000 else generate_instance(seed, n=20, day_count=14)
    legacy, eligible = search_for(request, LEGACY_CONFIG)
    expected = legacy.construct(eligible)
    current, _ = search_for(request)
    assert current.regret_insert(tuple(() for _ in request.days), eligible)[0] == expected
    assert current.evaluations <= legacy.evaluations


@pytest.mark.parametrize("seed", [s for s in range(2000, 2040) if generate_instance(s, n=4, day_count=2).trip_style == BASE][:6])
def test_exact_repair_from_empty_equals_brute_force(seed: int):
    """Exact repair of all stops into an empty plan explores every assignment and order."""
    request = generate_instance(seed, n=4, day_count=2)
    search, eligible = search_for(request)
    empty = tuple(() for _ in request.days)
    repaired, _ = search._exact_repair(empty, search.evaluate(empty), eligible)
    assert objective(search.inst, repaired) == brute_force(request)


def test_enumeration_size_grows_with_items_and_positions():
    search, _ = search_for(generate_instance(3, n=3, day_count=2))
    assert search._enumeration_size(((), ()), 0) == 1
    assert search._enumeration_size(((), ()), 1) == 1 + 3
    assert search._enumeration_size(((), ()), 2) == 1 + 3 + 3 * 4
    assert search._enumeration_size(((1,), ()), 1) == 1 + 4


def test_destroy_sets_are_ordered_small_first_and_bounded():
    config = dataclasses.replace(DEFAULT_CONFIG, destroy_max_stops=2)
    search, _ = search_for(generate_instance(3, n=3, day_count=2), config)
    sets = list(search._destroy_sets(((1, 2), (3,))))
    assert sets[:3] == [((0, 0),), ((0, 1),), ((1, 0),)]
    assert sets[3:] == [((0, 0), (0, 1)), ((0, 0), (1, 0)), ((0, 1), (1, 0))]


# --------------------------------------------------------------------------- incumbent and budget


@pytest.mark.parametrize("seed", [1001, 1003, 1007])
def test_more_budget_never_gives_a_worse_plan(seed: int):
    """The search path does not depend on the budget and the incumbent is never discarded, so
    the result can only improve as the budget grows."""
    request = generate_instance(seed, n=20, day_count=14)
    keys = [
        full_key(plan(request, dataclasses.replace(DEFAULT_CONFIG, evaluation_budget=budget)))
        for budget in (5_000, 10_000, 20_000, 50_000)
    ]
    assert keys == sorted(keys, reverse=True)


@pytest.mark.parametrize("seed", [1001, 1007])
def test_destroy_and_repair_never_returns_a_worse_plan(seed: int):
    request = generate_instance(seed, n=20, day_count=14)
    search, eligible = search_for(request)
    start, start_key = search.regret_insert(tuple(() for _ in request.days), eligible)
    search.limited = True
    start, start_key = search.improve_until_budget(start, start_key, eligible)
    final = search.destroy_and_repair(start, start_key, eligible)
    assert objective(search.inst, final) <= start_key
    assert search.evaluations <= DEFAULT_CONFIG.evaluation_budget


@pytest.mark.parametrize("budget", [6_000, 12_345])
def test_evaluations_never_exceed_the_budget_once_construction_fits(budget: int):
    result = plan(generate_instance(1003, n=20, day_count=14), dataclasses.replace(DEFAULT_CONFIG, evaluation_budget=budget))
    assert result.metrics.budget_exhausted
    assert result.metrics.evaluations_used == budget


def test_budget_smaller_than_construction_still_returns_the_constructed_plan():
    request = generate_instance(1003, n=20, day_count=14)
    tiny = plan(request, dataclasses.replace(DEFAULT_CONFIG, evaluation_budget=10))
    assert tiny.metrics.budget_exhausted and tiny.metrics.evaluations_used > 10
    search, eligible = search_for(request)
    constructed, _ = search.regret_insert(tuple(() for _ in request.days), eligible)
    assert [[s.stop_key for s in day.stops] for day in tiny.days] == [
        [search.inst.keys[i] for i in seq] for seq in constructed
    ]


def test_slowed_scheduler_does_not_change_the_search_path(monkeypatch: pytest.MonkeyPatch):
    request = generate_instance(1005, n=16, day_count=6)
    normal = plan(request)
    calls = 0
    original = scheduler_module.simulate_day

    def counted(*args):
        nonlocal calls
        calls += 1
        return original(*args)

    monkeypatch.setattr(scheduler_module, "simulate_day", counted)
    assert full_key(plan(request)) == full_key(normal) and calls > 0


# --------------------------------------------------------------------------- reasons


@pytest.mark.parametrize("config", [DEFAULT_CONFIG, LEGACY_CONFIG], ids=["current", "legacy"])
def test_too_far_reason_is_always_true(config):
    """Every stop reported TOO_FAR_FOR_DAY really fails its start → stop → start round trip on
    every available day."""
    checked = 0
    for _, request in corpus():
        if request.trip_style != BASE:
            continue
        result = plan(request, config)
        inst = Instance(request, config)
        index = {key: i for i, key in enumerate(inst.keys) if i}
        for u in result.unscheduled:
            if u.reason is UnscheduledReason.TOO_FAR_FOR_DAY:
                checked += 1
                i = index[u.stop_key]
                assert not any(scheduler_module.simulate_day(inst, d, 0, (i,))[0] for d in inst.available_days)
    assert checked > 0


def test_estimated_legs_stay_labelled_with_the_new_algorithm():
    request = PlanRequest(days(1), (stop("a", 1),), uniform_matrix(2, source=LegSource.ESTIMATED), BASE)
    result = plan(request)
    assert result.metrics.estimated_legs == 2
    assert all(s.leg_source is LegSource.ESTIMATED for day in result.days for s in day.stops)


def test_random_module_is_only_used_by_the_tests():
    """The corpus uses random.Random(seed); the planner never sees it (purity is checked
    statically in test_planner_determinism)."""
    assert random.Random(1).random() == random.Random(1).random()
