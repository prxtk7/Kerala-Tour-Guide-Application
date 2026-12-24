"""Quality benchmark against brute force and baselines (ITINERARY_ENGINE §11.3).

Synthetic instances only. Results are deterministic, so the measured figures are pinned per
algorithm version: any change is a behaviour change that needs a deliberate update here and in
ITINERARY_ENGINE §11.3 / DEVELOPMENT_PLAN Phase 5. The corpus (seeds, generator, sizes) is the
same for every algorithm and is not tuned to any of them.

* ``regret2-lns-1.2`` (current default) must meet the §11.3 targets under its own objective
  (level 4 = travel + daily overload cost, §7.8). Every instance carries its pace so that the
  workload term is exercised; the brute force uses the same objective as the algorithm compared.
  The corpus has no known weekly closures, so its figures equal those of ``regret2-lns-1.1``
  (``LNS_1_1_CONFIG``), which keeps its recorded figures.
* ``regret2-lns-1.0`` (``LNS_1_0_CONFIG``) and ``regret2-ls-1.0`` (the original Phase 5
  algorithm, ``LEGACY_CONFIG``) ignore the pace and keep their recorded figures; the missed
  targets of ``regret2-ls-1.0`` stay recorded as strict expected failures.
* Baselines A and B are travel-only references (no workload term) for every algorithm.
"""

from __future__ import annotations

import random
from functools import cache

import pytest

from app.planner import (
    DEFAULT_CONFIG,
    LNS_1_0_CONFIG,
    LNS_1_1_CONFIG,
    PlannerConfig,
    PlanRequest,
    Priority,
    plan,
)
from app.planner.config import LEGACY_CONFIG
from app.planner.scheduler import Instance
from tests.planner_support import (
    baseline_greedy_days,
    baseline_nearest_neighbour,
    brute_force,
    generate_instance,
    reference_overload,
    scheduled_counts,
)

BRUTE_FORCE_SEEDS = range(2000, 2100)  # n = 3–6, D = 1–3
BASELINE_SEEDS = range(3000, 3040)  # n = 10–20, D = 2–14; even seeds all NORMAL

CONFIGS = {
    "current": DEFAULT_CONFIG,
    "lns-1.1": LNS_1_1_CONFIG,
    "lns-1.0": LNS_1_0_CONFIG,
    "legacy": LEGACY_CONFIG,
}

# Measured on this corpus with each algorithm's default configuration:
# (exact matches, matching HIGH/NORMAL counts, baseline shortfalls).
RECORDED = {
    "regret2-ls-1.0+05f644a3": (74, 90, 7),
    "regret2-lns-1.0+26392fce": (97, 98, 0),
    "regret2-lns-1.1+f69eb9a7": (98, 98, 0),
    "regret2-lns-1.2+84bcc3d4": (98, 98, 0),
}


def _key(result, request: PlanRequest, config: PlannerConfig) -> tuple[int, int, int, int, int]:
    """Objective levels 1–5 of a planner result under ``config``'s objective (§3.3, §7.8)."""
    inst = Instance(request, config)
    overload = sum(
        reference_overload(inst, day.finish_min - day.departure_min) for day in result.days if day.stops
    )
    m = result.metrics
    return (-m.scheduled_high, -m.scheduled_normal, m.outside_listed_hours, m.travel_min + overload, m.wait_min)


def _brute_force_instance(seed: int) -> PlanRequest:
    rng = random.Random(seed)
    return generate_instance(seed, n=rng.randint(3, 6), day_count=rng.randint(1, 3), with_pace=True)


@cache
def exact_objectives(name: str) -> dict[int, tuple]:
    config: PlannerConfig = CONFIGS[name]
    return {seed: brute_force(_brute_force_instance(seed), config) for seed in BRUTE_FORCE_SEEDS}


@cache
def brute_force_comparison(name: str) -> list[tuple[int, tuple, tuple]]:
    config: PlannerConfig = CONFIGS[name]
    exact = exact_objectives(name)
    rows = []
    for seed in BRUTE_FORCE_SEEDS:
        request = _brute_force_instance(seed)
        rows.append((seed, _key(plan(request, config), request, config), exact[seed]))
    return rows


def _baseline_instance(seed: int) -> tuple[PlanRequest, bool]:
    rng = random.Random(seed)
    n = rng.randint(10, 20)
    all_normal = seed % 2 == 0
    request = generate_instance(
        seed,
        n=n,
        day_count=rng.randint(2, 14),
        priorities=[Priority.NORMAL] * n if all_normal else None,
        with_pace=True,
    )
    return request, all_normal


@cache
def baseline_counts() -> dict[int, tuple[tuple[int, int], tuple[int, int]]]:
    """Baselines A and B per instance, computed once and independently of any algorithm."""
    counts = {}
    for seed in BASELINE_SEEDS:
        request, _ = _baseline_instance(seed)
        inst = Instance(request, LNS_1_0_CONFIG)
        counts[seed] = (
            scheduled_counts(inst, baseline_nearest_neighbour(request)),
            scheduled_counts(inst, baseline_greedy_days(request)),
        )
    return counts


@cache
def baseline_comparison(name: str) -> list[tuple[int, bool, tuple[int, int], tuple[int, int], tuple[int, int]]]:
    config: PlannerConfig = CONFIGS[name]
    baselines = baseline_counts()
    rows = []
    for seed in BASELINE_SEEDS:
        request, all_normal = _baseline_instance(seed)
        result = plan(request, config)
        heuristic = (result.metrics.scheduled_high, result.metrics.scheduled_high + result.metrics.scheduled_normal)
        rows.append((seed, all_normal, heuristic, *baselines[seed]))
    return rows


def _shortfall(row) -> bool:
    """Fewer stops than a baseline: by count when all stops are NORMAL, otherwise by
    (HIGH stops, all stops), the order the objective uses."""
    _, all_normal, heuristic, a, b = row
    if all_normal:
        return heuristic[1] < a[1] or heuristic[1] < b[1]
    return heuristic < a or heuristic < b


@pytest.mark.parametrize("name", sorted(CONFIGS))
def test_heuristic_never_beats_the_exact_optimum(name: str):
    """Sanity check of both solvers: brute force is a lower bound on the objective."""
    for seed, heuristic, exact in brute_force_comparison(name):
        assert heuristic >= exact, seed


@pytest.mark.parametrize("name", sorted(CONFIGS))
def test_measurements_are_as_recorded(name: str):
    rows = brute_force_comparison(name)
    measured = (
        sum(h == e for _, h, e in rows),
        sum(h[:2] == e[:2] for _, h, e in rows),
        sum(_shortfall(row) for row in baseline_comparison(name)),
    )
    assert len(rows) == 100
    assert measured == RECORDED[CONFIGS[name].algorithm_version]


def test_current_algorithm_matches_the_exact_objective_on_95_percent():
    """ITINERARY_ENGINE §11.3 target for the current algorithm."""
    rows = brute_force_comparison("current")
    assert sum(h == e for _, h, e in rows) >= 95


def test_current_algorithm_never_schedules_fewer_stops_than_baselines():
    """ITINERARY_ENGINE §11.3 target for the current algorithm."""
    assert [row for row in baseline_comparison("current") if _shortfall(row)] == []


def test_lns_1_0_still_meets_its_targets():
    """regret2-lns-1.0 is unchanged and keeps meeting the §11.3 targets."""
    assert sum(h == e for _, h, e in brute_force_comparison("lns-1.0")) >= 95
    assert [row for row in baseline_comparison("lns-1.0") if _shortfall(row)] == []


def test_workload_term_never_costs_a_scheduled_destination():
    """§7.8: on both corpora regret2-lns-1.1 schedules at least as many (HIGH, all) stops as
    regret2-lns-1.0 on every instance. Measured property of the heuristic on this corpus;
    the objective guarantees it only for exact solutions (levels 1–2 precede level 4)."""
    for (seed, new, _), (_, old, _) in zip(
        brute_force_comparison("current"), brute_force_comparison("lns-1.0"), strict=True
    ):
        assert (-new[0], -new[0] - new[1]) >= (-old[0], -old[0] - old[1]), seed
    for new, old in zip(baseline_comparison("current"), baseline_comparison("lns-1.0"), strict=True):
        assert new[2] >= old[2], new[0]


@pytest.mark.xfail(
    strict=True,
    reason="Recorded result: regret2-ls-1.0 reaches 74 % exact matches (ITINERARY_ENGINE 11.3 target >= 95 %).",
)
def test_legacy_target_matches_exact_objective_on_95_percent():
    rows = brute_force_comparison("legacy")
    assert sum(h == e for _, h, e in rows) >= 95


@pytest.mark.xfail(
    strict=True,
    reason="Recorded result: regret2-ls-1.0 schedules fewer stops than baseline B on 7 of 40 instances.",
)
def test_legacy_target_never_schedules_fewer_stops_than_baselines():
    assert not any(_shortfall(row) for row in baseline_comparison("legacy"))
