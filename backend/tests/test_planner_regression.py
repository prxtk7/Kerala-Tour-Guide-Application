"""Regression fixtures (ITINERARY_ENGINE §11.4): fixed synthetic instances with snapshotted outputs,
one file per algorithm version.

Any output change fails here. Update only deliberately, with
``tests.planner_support.write_regression_fixtures``, and if behaviour changed also change the
algorithm version (PlannerConfig). ``regression.json`` is the original regret2-ls-1.0 snapshot
and ``regression_regret2-lns-1.0.json`` the regret2-lns-1.0 snapshot; both are kept unchanged.
``regression_regret2-lns-1.1.json`` snapshots the same instances with their pace passed to the
planner, which enables the regret2-lns-1.1 workload term (ITINERARY_ENGINE §7.8); it is kept
unchanged and now runs with ``LNS_1_1_CONFIG``. ``regression_regret2-lns-1.2.json`` snapshots the
current default (planner 1.2: known weekly closures) on the same paced instances. They have no
known closures, so every 1.2 result equals the 1.1 result apart from ``algorithm_version``.
"""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from app.planner import DEFAULT_CONFIG, LNS_1_0_CONFIG, LNS_1_1_CONFIG, PlannerConfig, plan, result_to_dict
from app.planner.config import LEGACY_CONFIG
from tests.planner_support import REGRESSION_CASES, regression_request, request_from_dict, request_to_dict

FIXTURE_DIR = Path(__file__).parent / "planner_fixtures"
# version → (fixture file, configuration, requests carry their pace)
VERSIONS: dict[str, tuple[str, PlannerConfig, bool]] = {
    "regret2-ls-1.0": ("regression.json", LEGACY_CONFIG, False),
    "regret2-lns-1.0": ("regression_regret2-lns-1.0.json", LNS_1_0_CONFIG, False),
    "regret2-lns-1.1": ("regression_regret2-lns-1.1.json", LNS_1_1_CONFIG, True),
    "regret2-lns-1.2": ("regression_regret2-lns-1.2.json", DEFAULT_CONFIG, True),
}


def _fixtures(version: str) -> dict:
    return json.loads((FIXTURE_DIR / VERSIONS[version][0]).read_text(encoding="utf-8"))


@pytest.mark.parametrize("version", sorted(VERSIONS))
def test_fixture_file_covers_every_case(version: str) -> None:
    assert sorted(_fixtures(version)) == sorted(REGRESSION_CASES)


@pytest.mark.parametrize("version", sorted(VERSIONS))
@pytest.mark.parametrize("name", sorted(REGRESSION_CASES))
def test_regression_fixture(version: str, name: str) -> None:
    case = _fixtures(version)[name]
    _, config, with_pace = VERSIONS[version]
    request = request_from_dict(case["request"])
    # The stored instance is still what the generator produces, and round-trips.
    assert request_to_dict(regression_request(name, with_pace=with_pace)) == case["request"]
    assert case["result"]["algorithm_version"] == config.algorithm_version
    assert json.loads(json.dumps(result_to_dict(plan(request, config)))) == case["result"]


def test_both_versions_snapshot_the_same_instances() -> None:
    legacy, current = _fixtures("regret2-ls-1.0"), _fixtures("regret2-lns-1.0")
    assert all(legacy[name]["request"] == current[name]["request"] for name in REGRESSION_CASES)


def test_lns_1_1_snapshots_the_same_instances_with_their_pace() -> None:
    earlier, paced = _fixtures("regret2-lns-1.0"), _fixtures("regret2-lns-1.1")
    for name in REGRESSION_CASES:
        request = dict(paced[name]["request"])
        assert request.pop("pace") in ("RELAXED", "MODERATE", "PACKED")
        assert request == earlier[name]["request"]


def test_lns_1_0_ignores_the_pace() -> None:
    """regret2-lns-1.0 gives its stored result for the paced instance too (no workload term)."""
    earlier, paced = _fixtures("regret2-lns-1.0"), _fixtures("regret2-lns-1.1")
    for name in REGRESSION_CASES:
        result = plan(request_from_dict(paced[name]["request"]), LNS_1_0_CONFIG)
        assert json.loads(json.dumps(result_to_dict(result))) == earlier[name]["result"]


def test_lns_1_2_snapshots_the_same_paced_instances() -> None:
    paced, current = _fixtures("regret2-lns-1.1"), _fixtures("regret2-lns-1.2")
    assert all(paced[name]["request"] == current[name]["request"] for name in REGRESSION_CASES)


def test_lns_1_2_equals_lns_1_1_without_known_closures() -> None:
    """Planner 1.2 changes nothing for stops without known closures: the stored 1.2 results
    equal the stored 1.1 results except for the algorithm version (same plans, times, issues,
    metrics and evaluation counts)."""
    paced, current = _fixtures("regret2-lns-1.1"), _fixtures("regret2-lns-1.2")
    for name in REGRESSION_CASES:
        earlier, later = dict(paced[name]["result"]), dict(current[name]["result"])
        assert earlier.pop("algorithm_version") == LNS_1_1_CONFIG.algorithm_version
        assert later.pop("algorithm_version") == DEFAULT_CONFIG.algorithm_version
        assert later == earlier
