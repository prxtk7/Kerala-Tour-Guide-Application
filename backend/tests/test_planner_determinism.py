"""Determinism, safety abort, fingerprint, purity and performance (ITINERARY_ENGINE §11.5, §11.7).

Planner-level acceptance: AC-025 and AC-033. The API halves of AC-032 (503 PLANNER_TIMEOUT,
nothing saved) belong to the itinerary API (Phase 7). Synthetic data only.
"""

from __future__ import annotations

import ast
import dataclasses
import os
import random
import subprocess
import sys
import time
from pathlib import Path

import pytest

from app.planner import (
    DEFAULT_CONFIG,
    LegSource,
    Pace,
    PlannerAborted,
    PlannerConfig,
    PlanRequest,
    Priority,
    RawLeg,
    TripStyle,
    build_matrix,
    plan,
    result_to_json,
)
from app.planner import scheduler as scheduler_module
from app.planner.config import LEGACY_CONFIG, LNS_1_0_CONFIG, LNS_1_1_CONFIG
from app.planner.optimiser import _Search
from app.planner.scheduler import Instance
from app.routing import GeoPoint, estimate_matrix
from tests.planner_support import days, generate_instance, random_point, request_to_json, stop

BACKEND = Path(__file__).resolve().parents[1]
PLANNER_DIR = BACKEND / "app" / "planner"


def large_instance(seed: int = 1003) -> PlanRequest:
    return generate_instance(seed, n=20, day_count=14)


def busy_instance(style: TripStyle, seed: int = 7) -> PlanRequest:
    """Adversarial instance (§11.5): 20 stops, 14 days, every stop feasible on every day."""
    rng = random.Random(seed)
    points = [random_point(rng, (10.0, 76.3), 0.08) for _ in range(21)]
    legs = estimate_matrix(points)
    raw = [
        [
            RawLeg(leg.drive_minutes, leg.distance_meters, True, leg.source)
            if leg
            else RawLeg(0, 0, True, LegSource.ESTIMATED)
            for leg in row
        ]
        for row in legs
    ]
    stops = tuple(
        stop(f"s{k:02d}", 100 + k, visit=60, priority=Priority.HIGH if k % 3 == 0 else Priority.NORMAL)
        for k in range(1, 21)
    )
    return PlanRequest(days(14, 480, 1200), stops, build_matrix(raw, Pace.MODERATE), style)


# --------------------------------------------------------------------------- AC-025


@pytest.mark.parametrize("seed", [5, 17, 1003, 1007])
def test_ac025_repeat_run_is_identical(seed: int) -> None:
    request = generate_instance(seed) if seed < 1000 else large_instance(seed)
    first, second = plan(request), plan(request)
    assert result_to_json(first) == result_to_json(second)
    assert first.algorithm_version == second.algorithm_version == DEFAULT_CONFIG.algorithm_version


@pytest.mark.parametrize("seed", [5, 1003])
def test_ac025_repeat_run_is_identical_for_the_legacy_algorithm(seed: int) -> None:
    request = generate_instance(seed) if seed < 1000 else large_instance(seed)
    assert result_to_json(plan(request, LEGACY_CONFIG)) == result_to_json(plan(request, LEGACY_CONFIG))


def test_ac025_identical_when_the_budget_is_exhausted() -> None:
    config = dataclasses.replace(DEFAULT_CONFIG, evaluation_budget=500)
    request = large_instance()
    first, second = plan(request, config), plan(request, config)
    assert first.metrics.budget_exhausted
    assert result_to_json(first) == result_to_json(second)


# --------------------------------------------------------------------------- AC-033


class _Spin:
    """Busy-wait delay: time.sleep is too coarse for microsecond delays on Windows."""

    def __init__(self, seconds: float) -> None:
        self.seconds = seconds
        self.calls = 0

    def wrap(self, original):
        def slowed(*args):
            self.calls += 1
            end = time.perf_counter() + self.seconds
            while time.perf_counter() < end:
                pass
            return original(*args)

        return slowed


@pytest.mark.parametrize("budget", [None, 500])
def test_ac033_slowed_scheduler_gives_identical_output(monkeypatch: pytest.MonkeyPatch, budget: int | None) -> None:
    config = DEFAULT_CONFIG if budget is None else dataclasses.replace(DEFAULT_CONFIG, evaluation_budget=budget)
    request = large_instance(1007)
    normal = plan(request, config)
    spin = _Spin(0.0002)
    monkeypatch.setattr(scheduler_module, "simulate_day", spin.wrap(scheduler_module.simulate_day))
    started = time.perf_counter()
    slowed = plan(request, config)
    elapsed = time.perf_counter() - started
    assert spin.calls > 100 and elapsed < 15  # really slowed, still below the safety limit
    assert result_to_json(slowed) == result_to_json(normal)
    assert slowed.metrics.evaluations_used == normal.metrics.evaluations_used
    assert slowed.metrics.budget_exhausted == normal.metrics.budget_exhausted
    if budget is not None:
        assert slowed.metrics.budget_exhausted


_CHILD = """
import sys
from app.planner import plan, result_to_json
from tests.planner_support import request_from_dict
import json
print(result_to_json(plan(request_from_dict(json.loads(sys.stdin.read())))))
"""


def _run_with_hash_seed(request_json: str, hash_seed: str) -> str:
    env = dict(os.environ, PYTHONHASHSEED=hash_seed)
    completed = subprocess.run(
        [sys.executable, "-c", _CHILD],
        input=request_json,
        capture_output=True,
        text=True,
        cwd=BACKEND,
        env=env,
        timeout=120,
        check=True,
    )
    return completed.stdout.strip()


def test_ac033_identical_across_processes_with_different_hash_seeds() -> None:
    request = large_instance(1007)
    expected = result_to_json(plan(request))
    payload = request_to_json(request)
    outputs = {seed: _run_with_hash_seed(payload, seed) for seed in ("0", "1", "4242", "random")}
    assert all(output == expected for output in outputs.values()), list(outputs)


# --------------------------------------------------------------------------- safety abort


def test_safety_abort_raises_and_returns_no_plan() -> None:
    calls = 0

    def cancelled_after_some_work() -> bool:
        nonlocal calls
        calls += 1
        return calls > 1500  # mid-search

    with pytest.raises(PlannerAborted) as caught:
        plan(large_instance(), is_cancelled=cancelled_after_some_work)
    assert caught.value.evaluations_used > 0


def test_polling_without_cancelling_changes_nothing() -> None:
    request = large_instance()
    polls = 0

    def never() -> bool:
        nonlocal polls
        polls += 1
        return False

    assert result_to_json(plan(request, is_cancelled=never)) == result_to_json(plan(request))
    assert polls > 0


# --------------------------------------------------------------------------- fingerprint


def _changed_values(config: PlannerConfig) -> list[PlannerConfig]:
    changed = []
    for field in dataclasses.fields(PlannerConfig):
        value = getattr(config, field.name)
        if field.name == "algorithm_id":
            new = "regret2-ls-1.0" if value == "regret2-lns-1.0" else "regret2-lns-1.0"
        elif field.name == "move_order":
            new = tuple(reversed(value))
        else:
            new = value + 1
        changed.append(dataclasses.replace(config, **{field.name: new}))
    return changed


def test_fingerprint_changes_with_every_configuration_value() -> None:
    fingerprints = [DEFAULT_CONFIG.fingerprint] + [c.fingerprint for c in _changed_values(DEFAULT_CONFIG)]
    assert len(set(fingerprints)) == len(fingerprints) == len(dataclasses.fields(PlannerConfig)) + 1
    assert PlannerConfig().fingerprint == DEFAULT_CONFIG.fingerprint
    assert len(DEFAULT_CONFIG.algorithm_version) <= 40  # itineraries.algorithm_version VARCHAR(40)


def test_fingerprint_is_stable_across_processes() -> None:
    code = "from app.planner import DEFAULT_CONFIG; print(DEFAULT_CONFIG.algorithm_version)"
    for hash_seed in ("0", "99"):
        output = subprocess.run(
            [sys.executable, "-c", code],
            capture_output=True,
            text=True,
            cwd=BACKEND,
            env=dict(os.environ, PYTHONHASHSEED=hash_seed),
            timeout=60,
            check=True,
        ).stdout.strip()
        assert output == DEFAULT_CONFIG.algorithm_version


def test_default_configuration_fingerprint_is_pinned() -> None:
    """A deliberate change to the defaults must update this value (and the documentation)."""
    assert DEFAULT_CONFIG.algorithm_version == "regret2-lns-1.2+84bcc3d4"
    # regret2-lns-1.1, regret2-lns-1.0 and the original Phase 5 algorithm keep their original
    # fingerprints.
    assert LNS_1_1_CONFIG.algorithm_version == "regret2-lns-1.1+f69eb9a7"
    assert LNS_1_0_CONFIG.algorithm_version == "regret2-lns-1.0+26392fce"
    assert LEGACY_CONFIG.algorithm_version == "regret2-ls-1.0+05f644a3"


def test_earlier_fingerprints_ignore_the_workload_settings() -> None:
    """The regret2-lns-1.1 fields are not part of the earlier algorithms' canonical JSON."""
    workload = {
        "workload_target_min_relaxed": 1,
        "workload_target_min_moderate": 2,
        "workload_target_min_packed": 3,
        "overload_weight_percent": 0,
    }
    for config in (LNS_1_0_CONFIG, LEGACY_CONFIG):
        assert dataclasses.replace(config, **workload).fingerprint == config.fingerprint
        assert "workload" not in config.canonical_json() and "overload" not in config.canonical_json()
    for name, value in workload.items():
        assert dataclasses.replace(DEFAULT_CONFIG, **{name: value}).fingerprint != DEFAULT_CONFIG.fingerprint


def test_legacy_fingerprint_ignores_the_new_algorithm_settings() -> None:
    changed = dataclasses.replace(LEGACY_CONFIG, destroy_max_stops=1, exact_repair_cap=0)
    assert changed.fingerprint == LEGACY_CONFIG.fingerprint
    assert dataclasses.replace(DEFAULT_CONFIG, destroy_max_stops=1).fingerprint != DEFAULT_CONFIG.fingerprint


@pytest.mark.parametrize(
    "overrides",
    [
        {"evaluation_budget": -1},
        {"buffer_factor_percent": 99},
        {"max_wait_min": "60"},
        {"move_order": ("RELOCATE", "RELOCATE")},
        {"move_order": ("TELEPORT",)},
        {"move_order": ()},
        {"algorithm_id": ""},
        {"algorithm_id": "regret2-ls-9.9"},
        {"destroy_max_stops": 0},
        {"exact_repair_cap": -1},
        {"pace_factor_percent_packed": 0},
        {"transition_min_relaxed": -5},
        {"algorithm_id": "regret2-lns-1.3"},
        {"workload_target_min_relaxed": 0},
        {"workload_target_min_moderate": "480"},
        {"workload_target_min_packed": -1},
        {"overload_weight_percent": -1},
        {"overload_weight_percent": 1.5},
    ],
)
def test_invalid_configuration_is_rejected(overrides: dict) -> None:
    with pytest.raises(ValueError):
        PlannerConfig(**overrides)


def test_move_order_is_part_of_the_configuration() -> None:
    request = generate_instance(11)
    reordered = dataclasses.replace(DEFAULT_CONFIG, move_order=("RELOCATE", "INSERT_UNSCHEDULED"))
    result = plan(request, reordered)
    assert result.algorithm_version == reordered.algorithm_version != DEFAULT_CONFIG.algorithm_version


# --------------------------------------------------------------------------- purity (NFR-015)

FORBIDDEN_MODULES = {
    "random", "time", "datetime", "os", "threading", "io", "socket", "pathlib", "subprocess",
    "sys", "asyncio", "multiprocessing", "concurrent", "logging", "shutil", "tempfile", "urllib",
    "http", "sqlite3", "sqlalchemy", "fastapi", "starlette", "pydantic", "httpx", "httpx2", "uuid",
    "secrets", "locale", "platform",
}
ALLOWED_APP_PREFIX = "app.planner"
FORBIDDEN_CALLS = {"open", "print", "input", "eval", "exec", "compile", "__import__", "hash", "id"}


def test_planner_package_is_pure() -> None:
    for path in sorted(PLANNER_DIR.glob("*.py")):
        tree = ast.parse(path.read_text(encoding="utf-8"), filename=str(path))
        for node in ast.walk(tree):
            if isinstance(node, ast.Import):
                names = [alias.name for alias in node.names]
            elif isinstance(node, ast.ImportFrom):
                names = [node.module or ""]
            else:
                names = []
            for name in names:
                root = name.split(".")[0]
                assert root not in FORBIDDEN_MODULES, f"{path.name} imports {name}"
                if root == "app":
                    assert name.startswith(ALLOWED_APP_PREFIX), f"{path.name} imports {name}"
            if isinstance(node, ast.Call) and isinstance(node.func, ast.Name):
                assert node.func.id not in FORBIDDEN_CALLS, f"{path.name} calls {node.func.id}()"
            if isinstance(node, ast.For) and isinstance(node.iter, (ast.Set, ast.SetComp)):
                pytest.fail(f"{path.name} iterates over a set literal")


# --------------------------------------------------------------------------- performance (§11.5)


@pytest.mark.parametrize("style", [TripStyle.BASE_CAMP, TripStyle.TOURING])
def test_nfr008_planner_target_on_the_adversarial_instance(style: TripStyle) -> None:
    request = busy_instance(style)
    started = time.perf_counter()
    result = plan(request)
    elapsed = time.perf_counter() - started
    assert elapsed <= 2.0, f"{style}: {elapsed:.2f} s, {result.metrics.evaluations_used} evaluations"
    assert result.unscheduled == ()


@pytest.mark.parametrize("style", [TripStyle.BASE_CAMP, TripStyle.TOURING])
def test_nfr008_full_evaluation_budget_fits_the_target(style: TripStyle) -> None:
    """Worst case: local search spending the whole default budget. Runs 50,000 local-search
    candidate evaluations on the adversarial instance and times them."""
    request = busy_instance(style)
    search = _Search(Instance(request, DEFAULT_CONFIG), DEFAULT_CONFIG, None)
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
