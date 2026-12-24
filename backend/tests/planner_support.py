"""Planner test support: builders, synthetic corpus, brute-force reference and baselines.

Everything here is synthetic test data (ITINERARY_ENGINE §11.2): random coordinates inside
the Kerala bounding box and random opening hours. No real destination is described.
"""

from __future__ import annotations

import json
import random
from collections.abc import Iterator, Sequence
from typing import Any

from app.planner import (
    DEFAULT_CONFIG,
    LNS_1_0_CONFIG,
    DayWindow,
    HoursStatus,
    LegSource,
    MatrixCell,
    Pace,
    PlannerConfig,
    PlanRequest,
    Priority,
    RawLeg,
    StopInput,
    TripStyle,
    build_matrix,
    visit_minutes,
)
from app.planner.scheduler import Instance, Plan, simulate_day
from app.routing import EstimatorParams, GeoPoint, estimate_matrix

# Kerala bounding box used by the catalogue importer (app.services.catalogue_csv).
LATITUDE_RANGE = (8.0, 13.0)
LONGITUDE_RANGE = (74.5, 77.6)

ALL_DAYS = 7


def hours(*intervals: tuple[int, int], weekdays: Sequence[int] = range(1, 8)) -> tuple:
    """Same intervals on the given ISO weekdays, none on the others."""
    return tuple(tuple(intervals) if w in weekdays else () for w in range(1, 8))


def stop(
    key: str,
    destination_id: int,
    *,
    visit: int = 60,
    priority: Priority = Priority.NORMAL,
    status: HoursStatus = HoursStatus.ALWAYS_OPEN,
    weekly: tuple = ((),) * 7,
    defaulted: bool = False,
    closed: frozenset[int] = frozenset(),
) -> StopInput:
    return StopInput(key, destination_id, priority, visit, defaulted, status, weekly, closed)


def uniform_matrix(
    size: int,
    travel: int = 30,
    source: LegSource = LegSource.ESTIMATED,
    overrides: dict[tuple[int, int], int | None] | None = None,
) -> tuple[tuple[MatrixCell, ...], ...]:
    """Hand-made buffered matrix: every leg ``travel`` minutes unless overridden (None = no route)."""
    overrides = overrides or {}
    rows = []
    for i in range(size):
        row = []
        for j in range(size):
            value = 0 if i == j else overrides.get((i, j), travel)
            if value is None:
                row.append(MatrixCell(None, None, None, False, LegSource.OSRM))
            else:
                row.append(MatrixCell(value, value, value * 500, True, source))
        rows.append(tuple(row))
    return tuple(rows)


def days(count: int, start: int = 480, end: int = 1080, first_weekday: int = 1) -> tuple[DayWindow, ...]:
    return tuple(
        DayWindow(d + 1, (first_weekday - 1 + d) % 7 + 1, start, end) for d in range(count)
    )


# --------------------------------------------------------------------------- serialisation


def request_to_dict(request: PlanRequest) -> dict[str, Any]:
    """Serialised request. ``pace`` is written only when set, so requests without a pace (every
    regret2-ls-1.0 / regret2-lns-1.0 fixture) keep their stored form; likewise a stop's
    ``known_closed_weekdays`` (planner 1.2) only when it has any."""
    data = {
        "trip_style": str(request.trip_style),
        "today_now_min": request.today_now_min,
        "days": [[d.day_number, d.weekday, d.start_min, d.end_min] for d in request.days],
        "stops": [
            {
                "stop_key": s.stop_key,
                "destination_id": s.destination_id,
                "priority": str(s.priority),
                "visit_min": s.visit_min,
                "duration_defaulted": s.duration_defaulted,
                "hours_status": str(s.hours_status),
                "weekly_intervals": [[list(i) for i in day] for day in s.weekly_intervals],
            }
            | (
                {"known_closed_weekdays": sorted(s.known_closed_weekdays)}
                if s.known_closed_weekdays
                else {}
            )
            for s in request.stops
        ],
        "matrix": [
            [[c.travel_min, c.drive_min, c.distance_m, c.exists, str(c.source)] for c in row]
            for row in request.matrix
        ],
    }
    if request.pace is not None:
        data["pace"] = str(request.pace)
    return data


def request_from_dict(data: dict[str, Any]) -> PlanRequest:
    return PlanRequest(
        days=tuple(DayWindow(*d) for d in data["days"]),
        stops=tuple(
            StopInput(
                s["stop_key"],
                s["destination_id"],
                Priority(s["priority"]),
                s["visit_min"],
                s["duration_defaulted"],
                HoursStatus(s["hours_status"]),
                tuple(tuple(tuple(i) for i in day) for day in s["weekly_intervals"]),
                frozenset(s.get("known_closed_weekdays", ())),
            )
            for s in data["stops"]
        ),
        matrix=tuple(
            tuple(MatrixCell(c[0], c[1], c[2], c[3], LegSource(c[4])) for c in row)
            for row in data["matrix"]
        ),
        trip_style=TripStyle(data["trip_style"]),
        today_now_min=data["today_now_min"],
        pace=Pace(data["pace"]) if "pace" in data else None,
    )


def request_to_json(request: PlanRequest) -> str:
    return json.dumps(request_to_dict(request), sort_keys=True, separators=(",", ":"))


# --------------------------------------------------------------------------- synthetic corpus


def _random_hours(rng: random.Random, status: HoursStatus) -> tuple:
    if status not in (HoursStatus.VERIFIED, HoursStatus.UNVERIFIED):
        return ((),) * 7
    weekly = []
    for _ in range(ALL_DAYS):
        roll = rng.random()
        if roll < 0.15:
            weekly.append(())  # closed (VERIFIED) or not listed (UNVERIFIED)
        elif roll < 0.40:  # split hours
            morning_open = rng.choice(range(360, 601, 30))
            morning_close = morning_open + rng.choice(range(120, 241, 30))
            evening_open = morning_close + rng.choice(range(30, 151, 30))
            evening_close = min(1410, evening_open + rng.choice(range(120, 301, 30)))
            weekly.append(((morning_open, morning_close), (evening_open, evening_close)))
        else:
            open_min = rng.choice(range(360, 661, 30))
            close_min = min(1410, open_min + rng.choice(range(240, 721, 30)))
            weekly.append(((open_min, close_min),))
    return tuple(weekly)


def random_point(rng: random.Random, centre: tuple[float, float], spread: float) -> GeoPoint:
    lat = min(max(centre[0] + rng.uniform(-spread, spread), LATITUDE_RANGE[0]), LATITUDE_RANGE[1])
    lon = min(max(centre[1] + rng.uniform(-spread, spread), LONGITUDE_RANGE[0]), LONGITUDE_RANGE[1])
    return GeoPoint(round(lat, 5), round(lon, 5))


def generate_instance(
    seed: int,
    *,
    n: int | None = None,
    day_count: int | None = None,
    trip_style: TripStyle | None = None,
    priorities: Sequence[Priority] | None = None,
    config: PlannerConfig = DEFAULT_CONFIG,
    with_pace: bool = False,
) -> PlanRequest:
    """A reproducible synthetic instance (fixed seed): estimator travel times, random hours
    including split and closed days, random windows, sometimes the "today" rule and missing routes.

    ``with_pace`` also passes the instance's (randomly chosen) pace to the planner, which enables
    the regret2-lns-1.1 workload term. It changes nothing else: the same seed gives the same
    windows, stops and matrix either way, and earlier algorithms ignore the pace."""
    rng = random.Random(seed)
    n = n if n is not None else rng.randint(1, 12)
    day_count = day_count if day_count is not None else rng.randint(1, 5)
    trip_style = trip_style or rng.choice([TripStyle.BASE_CAMP, TripStyle.TOURING])
    pace = rng.choice(list(Pace))
    centre = (rng.uniform(*LATITUDE_RANGE), rng.uniform(*LONGITUDE_RANGE))
    spread = rng.choice([0.15, 0.3, 0.6, 1.0])
    points = [random_point(rng, centre, spread) for _ in range(n + 1)]
    params = EstimatorParams(config.estimator_circuity_percent, config.estimator_avg_speed_kmh)
    estimated = estimate_matrix(points, params)
    missing = rng.random() < 0.2
    raw = []
    for i in range(n + 1):
        row = []
        for j in range(n + 1):
            leg = estimated[i][j]
            if leg is None:
                row.append(RawLeg(0, 0, True, LegSource.ESTIMATED))
            elif missing and rng.random() < 0.08:
                row.append(RawLeg(None, None, False, LegSource.OSRM))
            else:
                row.append(RawLeg(leg.drive_minutes, leg.distance_meters, True, leg.source))
        raw.append(row)
    matrix = build_matrix(raw, pace, config)

    first_weekday = rng.randint(1, 7)
    default_start = rng.choice(range(360, 601, 30))
    default_end = rng.choice(range(960, 1261, 30))
    windows = []
    for d in range(day_count):
        start, end = default_start, default_end
        if rng.random() < 0.2:
            start = rng.choice(range(420, 781, 30))
            end = max(start + 120, rng.choice(range(900, 1201, 30)))
        windows.append(DayWindow(d + 1, (first_weekday - 1 + d) % 7 + 1, start, end))
    today = None
    if rng.random() < 0.15:
        today = rng.randint(windows[0].start_min, windows[0].end_min - 1)

    stops = []
    for k in range(n):
        status = rng.choices(
            [HoursStatus.VERIFIED, HoursStatus.UNVERIFIED, HoursStatus.UNKNOWN, HoursStatus.ALWAYS_OPEN],
            weights=[45, 25, 15, 15],
        )[0]
        defaulted = rng.random() < 0.3
        visit = visit_minutes(rng.choice([30, 45, 60, 90, 120, 180]), pace, config)
        priority = (
            priorities[k]
            if priorities is not None
            else (Priority.HIGH if rng.random() < 0.35 else Priority.NORMAL)
        )
        stops.append(
            StopInput(f"s{k + 1:02d}", 1000 + k + 1, priority, visit, defaulted, status, _random_hours(rng, status))
        )
    return PlanRequest(tuple(windows), tuple(stops), matrix, trip_style, today, pace if with_pace else None)


def corpus(with_pace: bool = False) -> Iterator[tuple[int, PlanRequest]]:
    """The invariant corpus: 70 small and medium instances plus 10 large ones. ``with_pace``
    gives the same instances with their pace passed to the planner (regret2-lns-1.1 workload)."""
    for seed in range(70):
        yield seed, generate_instance(seed, with_pace=with_pace)
    for seed in range(1000, 1010):
        rng = random.Random(seed)
        yield seed, generate_instance(
            seed, n=rng.randint(13, 20), day_count=rng.randint(3, 14), with_pace=with_pace
        )


# --------------------------------------------------------------------------- reference solvers


def reference_overload(inst: Instance, workload_min: int) -> int:
    """§7.8 daily overload cost, written independently of the planner: weight (percent) ×
    minutes above the comfortable target, rounded down; 0 when the term is off."""
    if inst.overload_weight == 0:
        return 0
    return max(0, workload_min - inst.workload_target) * inst.overload_weight // 100


def objective(inst: Instance, plan: Plan) -> tuple[int, int, int, int, int] | None:
    """Objective levels 1–5 (§3.3) of a plan, or None if infeasible. Independent of the optimiser.
    Level 4 is travel plus the summed daily overload costs (regret2-lns-1.1, §7.8; zero for
    earlier algorithms and for requests without a pace)."""
    pos = 0
    high = normal = outside = travel = wait = 0
    for d, seq in enumerate(plan):
        feasible, day_travel, day_wait, day_outside, day_load = simulate_day(
            inst, d, 0 if inst.base_camp else pos, seq
        )
        if not feasible:
            return None
        travel += day_travel + reference_overload(inst, day_load)
        wait += day_wait
        outside += day_outside
        high += sum(inst.high[i] for i in seq)
        normal += sum(not inst.high[i] for i in seq)
        if seq and not inst.base_camp:
            pos = seq[-1]
    return (-high, -normal, outside, travel, wait)


def brute_force(request: PlanRequest, config: PlannerConfig = DEFAULT_CONFIG) -> tuple[int, int, int, int, int]:
    """Exact best objective (levels 1–5) by enumerating every assignment and order (n ≤ 6, D ≤ 3)."""
    inst = Instance(request, config)
    day_count = len(request.days)
    best: tuple[int, int, int, int, int] | None = None

    def extend(plan: Plan, next_stop: int) -> None:
        nonlocal best
        if next_stop > inst.n:
            key = objective(inst, plan)
            if key is not None and (best is None or key < best):
                best = key
            return
        extend(plan, next_stop + 1)  # leave unscheduled
        for d in range(day_count):
            seq = plan[d]
            for p in range(len(seq) + 1):
                new_seq = seq[:p] + (next_stop,) + seq[p:]
                extend(plan[:d] + (new_seq,) + plan[d + 1 :], next_stop + 1)

    extend(tuple(() for _ in range(day_count)), 1)
    assert best is not None  # the empty plan is feasible
    return best


def baseline_nearest_neighbour(request: PlanRequest, config: PlannerConfig = LNS_1_0_CONFIG) -> Plan:
    """Baseline A: nearest-neighbour order from the start, then fill days in that order.

    Baselines use a configuration without the workload term (§7.8), so they stay the same
    travel-only references for every algorithm."""
    inst = Instance(request, config)
    order: list[int] = []
    pos, left = 0, list(range(1, inst.n + 1))
    while left:
        reachable = [i for i in left if inst.travel[pos][i] is not None]
        candidates = reachable or left
        nxt = min(candidates, key=lambda i: (inst.travel[pos][i] if inst.travel[pos][i] is not None else 10**9, inst.keys[i]))
        order.append(nxt)
        left.remove(nxt)
        pos = nxt
    plan: Plan = tuple(() for _ in request.days)
    day = 0
    for i in order:
        for d in range(day, len(request.days)):
            candidate = plan[:d] + (plan[d] + (i,),) + plan[d + 1 :]
            if objective(inst, candidate) is not None:
                plan, day = candidate, d
                break
    return plan


def baseline_greedy_days(request: PlanRequest, config: PlannerConfig = LNS_1_0_CONFIG) -> Plan:
    """Baseline B: fill day 1, then day 2, …, each time appending the feasible stop that adds
    the least travel (ties by stop key)."""
    inst = Instance(request, config)
    plan: Plan = tuple(() for _ in request.days)
    left = sorted(range(1, inst.n + 1), key=lambda i: inst.keys[i])
    for d in range(len(request.days)):
        while True:
            current = objective(inst, plan)
            assert current is not None
            best = None
            for i in left:
                candidate = plan[:d] + (plan[d] + (i,),) + plan[d + 1 :]
                key = objective(inst, candidate)
                if key is None:
                    continue
                added = key[3] - current[3]
                if best is None or added < best[0]:
                    best = (added, i, candidate)
            if best is None:
                break
            plan = best[2]
            left.remove(best[1])
    return plan


def scheduled_counts(inst: Instance, plan: Plan) -> tuple[int, int]:
    high = sum(inst.high[i] for seq in plan for i in seq)
    total = sum(len(seq) for seq in plan)
    return high, total


# --------------------------------------------------------------------------- regression fixtures

REGRESSION_CASES: dict[str, tuple[int, dict[str, Any]]] = {
    "small_mixed": (3, {}),
    "base_camp_medium": (21, {"n": 9, "day_count": 3, "trip_style": TripStyle.BASE_CAMP}),
    "touring_medium": (22, {"n": 10, "day_count": 4, "trip_style": TripStyle.TOURING}),
    "base_camp_large": (1001, {"n": 20, "day_count": 14, "trip_style": TripStyle.BASE_CAMP}),
    "touring_large": (1002, {"n": 20, "day_count": 14, "trip_style": TripStyle.TOURING}),
    "capacity_bound": (4040, {"n": 16, "day_count": 2}),
}


def regression_request(name: str, with_pace: bool = False) -> PlanRequest:
    seed, kwargs = REGRESSION_CASES[name]
    return generate_instance(seed, with_pace=with_pace, **kwargs)


def write_regression_fixtures(
    path: str, config: PlannerConfig = DEFAULT_CONFIG, with_pace: bool = True
) -> None:
    """Deliberate fixture update (§11.4): run only when a behaviour change is intended.

    One file per algorithm version: ``regression.json`` holds regret2-ls-1.0 (LEGACY_CONFIG),
    ``regression_regret2-lns-1.0.json`` regret2-lns-1.0 (LNS_1_0_CONFIG; requests without a
    pace), ``regression_regret2-lns-1.1.json`` regret2-lns-1.1 (LNS_1_1_CONFIG; same instances,
    each with its pace, so the workload term is exercised) and
    ``regression_regret2-lns-1.2.json`` the current default on the same paced instances.
    """
    from app.planner import plan, result_to_dict

    cases = {}
    for name in REGRESSION_CASES:
        request = regression_request(name, with_pace=with_pace)
        cases[name] = {"request": request_to_dict(request), "result": result_to_dict(plan(request, config))}
    with open(path, "w", encoding="utf-8", newline="\n") as handle:
        json.dump(cases, handle, sort_keys=True, indent=1)
        handle.write("\n")
