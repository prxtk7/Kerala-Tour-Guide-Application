"""Canonical JSON form of planner results (AC-025: compared byte for byte)."""

from __future__ import annotations

import json
from dataclasses import asdict
from typing import Any

from app.planner.model import PlanResult, ScheduleResult


def result_to_dict(result: PlanResult | ScheduleResult) -> dict[str, Any]:
    return asdict(result)


def result_to_json(result: PlanResult | ScheduleResult) -> str:
    """Sorted keys, no whitespace; enum members serialise as their string values."""
    return json.dumps(result_to_dict(result), sort_keys=True, separators=(",", ":"), ensure_ascii=True)
