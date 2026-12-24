"""Invariant tests on the synthetic corpus (ITINERARY_ENGINE §11.2; AC-021 at planner level).

The corpus is generated from fixed seeds: synthetic coordinates inside the Kerala bounding box,
estimator travel times, random hours including split and closed days. It is not real data.
"""

from __future__ import annotations

import pytest

from app.planner import (
    DEFAULT_CONFIG,
    PlannerConfig,
    HoursStatus,
    PlanRequest,
    PlanResult,
    Severity,
    UnscheduledReason,
    plan,
)
from app.planner.config import LEGACY_CONFIG, LNS_1_0_CONFIG
from app.planner.model import ISSUE_SEVERITY
from app.planner.scheduler import Instance, ceil5
from tests.planner_support import corpus, objective

CORPUS = list(corpus())
# The same instances with their pace passed to the planner (regret2-lns-1.1 workload term).
PACED_CORPUS = list(corpus(with_pace=True))
CONFIGS = {"current": DEFAULT_CONFIG, "lns-1.0": LNS_1_0_CONFIG, "legacy": LEGACY_CONFIG}


def _check_invariants(
    request: PlanRequest, result: PlanResult, config: PlannerConfig, searches: int = 1
) -> None:
    """``searches``: evaluation budgets the algorithm may spend (regret2-lns-1.1 with a pace
    runs up to three searches, each within the budget, §7.8)."""
    stops = {s.stop_key: s for s in request.stops}

    # Every requested stop appears exactly once, scheduled or unscheduled (FR-053, H-1).
    scheduled = [s.stop_key for day in result.days for s in day.stops]
    unscheduled = [u.stop_key for u in result.unscheduled]
    assert sorted(scheduled + unscheduled) == sorted(stops)
    assert len(set(scheduled)) == len(scheduled)

    # The final Scheduler pass reports no violation.
    for day in result.days:
        codes = list(day.issues) + [code for s in day.stops for code in s.issues]
        assert all(ISSUE_SEVERITY[code] is not Severity.VIOLATION for code in codes)

    for window, day in zip(request.days, result.days, strict=True):
        start = window.start_min
        if window.day_number == 1 and request.today_now_min is not None:
            start = max(start, ceil5(request.today_now_min))
        # Every day lies within its window (H-2, H-3).
        if day.stops:
            assert start <= day.departure_min
            assert day.finish_min <= window.end_min
        previous_leave = day.departure_min
        for s in day.stops:
            assert s.arrival_min >= previous_leave
            assert s.visit_start_min == s.arrival_min + s.wait_min
            assert s.departure_min == s.visit_start_min + s.visit_min
            assert 0 <= s.wait_min <= config.max_wait_min
            previous_leave = s.departure_min
            # Every visit to a VERIFIED destination lies inside one opening interval (H-4).
            source = stops[s.stop_key]
            if source.hours_status == HoursStatus.VERIFIED:
                intervals = source.weekly_intervals[window.weekday - 1]
                assert any(o <= s.visit_start_min and s.departure_min <= c for o, c in intervals)

    assert result.metrics.evaluations_used <= searches * config.evaluation_budget
    assert result.algorithm_version == config.algorithm_version


def _check_replace_local_optimum(request: PlanRequest, result: PlanResult, config: PlannerConfig) -> None:
    """With the budget not exhausted: replacing any scheduled NORMAL stop by any unscheduled
    HIGH stop, at any position, is infeasible (the Replace move's local-optimum property)."""
    inst = Instance(request, config)
    index = {key: i for i, key in enumerate(inst.keys) if i}
    current = tuple(tuple(index[s.stop_key] for s in day.stops) for day in result.days)
    high_left = [
        index[u.stop_key]
        for u in result.unscheduled
        if u.reason is UnscheduledReason.INSUFFICIENT_TIME and inst.high[index[u.stop_key]]
    ]
    for h in high_left:
        for d, seq in enumerate(current):
            for k, m in enumerate(seq):
                if inst.high[m]:
                    continue
                reduced = current[:d] + (seq[:k] + seq[k + 1 :],) + current[d + 1 :]
                for d2, seq2 in enumerate(reduced):
                    for p in range(len(seq2) + 1):
                        candidate = reduced[:d2] + (seq2[:p] + (h,) + seq2[p:],) + reduced[d2 + 1 :]
                        assert objective(inst, candidate) is None


@pytest.mark.parametrize("name", sorted(CONFIGS))
@pytest.mark.parametrize(("seed", "request_"), CORPUS, ids=[f"seed{seed}" for seed, _ in CORPUS])
def test_ac021_corpus_invariants(seed: int, request_: PlanRequest, name: str) -> None:
    config = CONFIGS[name]
    result = plan(request_, config)
    _check_invariants(request_, result, config)
    if not result.metrics.budget_exhausted:
        _check_replace_local_optimum(request_, result, config)


@pytest.mark.parametrize(("seed", "request_"), PACED_CORPUS, ids=[f"seed{seed}" for seed, _ in PACED_CORPUS])
def test_ac021_corpus_invariants_with_the_workload_term(seed: int, request_: PlanRequest) -> None:
    """Every invariant also holds when the comfortable-workload term is active (§7.8)."""
    result = plan(request_, DEFAULT_CONFIG)
    _check_invariants(request_, result, DEFAULT_CONFIG, searches=3)
    if not result.metrics.budget_exhausted:
        _check_replace_local_optimum(request_, result, DEFAULT_CONFIG)


def test_corpus_exercises_the_interesting_cases() -> None:
    """Guards the corpus itself: it must contain the situations the invariants are about."""
    results = [(request, plan(request)) for _, request in CORPUS]
    reasons = {u.reason for _, result in results for u in result.unscheduled}
    assert {
        UnscheduledReason.INSUFFICIENT_TIME,
        UnscheduledReason.CLOSED_ON_ALL_TRIP_DAYS,
        UnscheduledReason.VISIT_LONGER_THAN_OPENING,
    } <= reasons
    assert any(r.trip_style == "TOURING" for r, _ in results)
    assert any(r.trip_style == "BASE_CAMP" for r, _ in results)
    assert any(r.today_now_min is not None for r, _ in results)
    assert any(not cell.exists for r, _ in results for row in r.matrix for cell in row)
    assert any(
        len(s.weekly_intervals[w]) == 2 for r, _ in results for s in r.stops for w in range(7)
    )
    assert any(res.metrics.outside_listed_hours for _, res in results)
    assert any(len(r.stops) >= 18 and len(r.days) >= 10 for r, _ in results)
