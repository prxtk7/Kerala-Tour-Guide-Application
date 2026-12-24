"""Optimisers ``regret2-lns-1.2`` (default), ``regret2-lns-1.1``, ``regret2-lns-1.0`` and
``regret2-ls-1.0`` (ITINERARY_ENGINE §7, §7.7, §7.8).

``regret2-lns-1.2`` runs exactly the ``regret2-lns-1.1`` search, objective and safeguard; the
only change is in the Scheduler and pre-check, which treat known weekly closures as closed days
(``scheduler._visit_start``, ``precheck.precheck``). The safeguard's travel-only reference search
uses the same Instance rules, so it also respects known closures.

``regret2-lns-1.1`` is ``regret2-lns-1.0`` with one change: objective level 4 adds, per day, a
weighted penalty for workload above the pace's comfortable target (``scheduler.overload_cost``).
Every stage (regret insertion, local search, destroy-and-repair, exact repair) compares plans
through ``evaluate``, so all of them see the same objective. With the term off (earlier
algorithms, or a request without a pace) every key is exactly the ``regret2-lns-1.0`` key and
``regret2-lns-1.1`` runs exactly the ``regret2-lns-1.0`` search.

With the term on, the changed objective also changes the search path, and a heuristic path can
end in a different local optimum. A safeguard therefore makes ``regret2-lns-1.1`` never worse,
under its own objective, than the ``regret2-lns-1.0`` plan for the same request: that unchanged
travel-only search also runs (its own budget), and if its plan is strictly better under the
``regret2-lns-1.1`` objective — for example because it schedules more destinations — the
workload-aware local search and destroy-and-repair continue from it (a third budget). This is a
choice between search results by the objective, not a balancing step after the search.

``regret2-ls-1.0``: regret-2 insertion + deterministic local search (the original Phase 5
algorithm, kept selectable with ``LEGACY_CONFIG``). ``regret2-lns-1.0`` adds a day-swap move,
removes pre-check rule 4 as an exclusion and, after local search, runs a deterministic
destroy-and-repair loop that only ever replaces the best plan by a strictly better one.

``plan()`` is a pure function of ``(PlanRequest, PlannerConfig)`` (§7.4):

* integer arithmetic only; every loop runs over explicitly ordered sequences (day, position,
  stop key) and never over a ``set``;
* no randomness, clock, environment or threads;
* the search stops after ``evaluation_budget`` Scheduler evaluations, never on time;
* ``is_cancelled`` is polled between evaluations for the wall-clock safety abort only. Polling
  never changes which move is chosen; if it returns true, ``PlannerAborted`` is raised and no
  plan of any kind is returned.
"""

from __future__ import annotations

import itertools
from collections.abc import Callable, Iterator

from app.planner import scheduler
from app.planner.config import (
    DEFAULT_CONFIG,
    MOVE_DAY_SWAP,
    MOVE_INSERT_UNSCHEDULED,
    MOVE_OR_OPT,
    MOVE_RELOCATE,
    MOVE_REPLACE,
    MOVE_SWAP,
    MOVE_TWO_OPT,
    PlannerConfig,
)
from app.planner.model import (
    PlanMetrics,
    PlannerAborted,
    PlanRequest,
    PlanResult,
    UnscheduledReason,
    UnscheduledStop,
)
from app.planner.precheck import precheck, round_trip_misfits
from app.planner.scheduler import Instance, Plan
from app.planner.validation import validate_request

INFINITY = 10**15

# Objective levels 1–5 of §3.3 as a tuple to minimise; level 6 (tie-break) is computed only
# when levels 1–5 are equal. Level 4 is travel minutes plus, in regret2-lns-1.1, the summed
# daily overload costs (§7.8).
Key = tuple[int, int, int, int, int]


class _BudgetExhausted(Exception):
    """Internal: the evaluation budget is spent (regret2-lns-1.0 search phase only)."""


def _insert(plan: Plan, day: int, position: int, items: tuple[int, ...]) -> Plan:
    seq = plan[day]
    return plan[:day] + (seq[:position] + items + seq[position:],) + plan[day + 1 :]


def _remove(plan: Plan, day: int, position: int, length: int = 1) -> Plan:
    seq = plan[day]
    return plan[:day] + (seq[:position] + seq[position + length :],) + plan[day + 1 :]


class _Search:
    def __init__(
        self, inst: Instance, config: PlannerConfig, is_cancelled: Callable[[], bool] | None
    ) -> None:
        self.inst = inst
        self.config = config
        self.is_cancelled = is_cancelled
        self.evaluations = 0
        self.budget_exhausted = False
        # regret2-lns-1.1 safeguard searches (§7.8), reported in the plan metrics.
        self.extra_evaluations = 0
        self.extra_budget_exhausted = False
        # regret2-lns-1.0: once construction is done, every evaluation is checked against the
        # budget; reaching it unwinds to the incumbent (best) plan.
        self.limited = False
        # Pure memo of day simulations; it changes speed only, never a result.
        self._memo: dict[tuple[int, int, tuple[int, ...]], scheduler.DaySummary] = {}

    # ------------------------------------------------------------------ evaluation

    def _poll(self) -> None:
        if self.is_cancelled is not None and self.is_cancelled():
            raise PlannerAborted(self.evaluations)

    def _day(self, d: int, start: int, seq: tuple[int, ...]) -> scheduler.DaySummary:
        memo_key = (d, start, seq)
        summary = self._memo.get(memo_key)
        if summary is None:
            if len(self._memo) >= 500_000:
                self._memo.clear()
            # Looked up on the module so tests can wrap the Scheduler (AC-033 slow machine).
            summary = scheduler.simulate_day(self.inst, d, start, seq)
            self._memo[memo_key] = summary
        return summary

    def evaluate(self, plan: Plan) -> Key | None:
        """One Scheduler evaluation of a whole plan; ``None`` if any day is infeasible."""
        self._poll()
        if self.limited and self.evaluations >= self.config.evaluation_budget:
            raise _BudgetExhausted
        self.evaluations += 1
        return self.key_of(plan)

    def key_of(self, plan: Plan) -> Key | None:
        """Objective key of ``plan`` without counting an evaluation (comparisons outside the
        search, such as the regret2-lns-1.1 safeguard)."""
        inst = self.inst
        base_camp = inst.base_camp
        high_flags = inst.high
        weighted = inst.overload_weight != 0
        pos = 0
        high = normal = outside = travel = wait = 0
        for d, seq in enumerate(plan):
            feasible, day_travel, day_wait, day_outside, day_load = self._day(d, 0 if base_camp else pos, seq)
            if not feasible:
                return None
            if weighted:
                travel += scheduler.overload_cost(inst, day_load)
            travel += day_travel
            wait += day_wait
            outside += day_outside
            for i in seq:
                if high_flags[i]:
                    high += 1
                else:
                    normal += 1
            if seq and not base_camp:
                pos = seq[-1]
        return (-high, -normal, outside, travel, wait)

    def round_trip_fits(self, d: int, i: int) -> bool:
        """Pre-check rule 4: stop ``i`` alone on day ``d`` (counted as an evaluation)."""
        self._poll()
        self.evaluations += 1
        return self._day(d, 0, (i,))[0]

    def _tiebreak(self, plan: Plan) -> tuple[tuple[int, int, int], ...]:
        ids = self.inst.destination_ids
        numbers = self.inst.day_numbers
        return tuple(
            (numbers[d], k + 1, ids[i]) for d, seq in enumerate(plan) for k, i in enumerate(seq)
        )

    def _better(self, key: Key, plan: Plan, best_key: Key, best_plan: Plan) -> bool:
        if key != best_key:
            return key < best_key
        return self._tiebreak(plan) < self._tiebreak(best_plan)

    # ------------------------------------------------------------------ construction (§7.2)

    def _positions(self, plan: Plan) -> Iterator[tuple[int, int]]:
        for d in self.inst.available_days:
            for p in range(len(plan[d]) + 1):
                yield d, p

    def construct(self, eligible: list[int]) -> Plan:
        inst = self.inst
        penalty = self.config.outside_penalty
        plan: Plan = tuple(() for _ in inst.day_numbers)
        current = self.evaluate(plan)
        assert current is not None  # an empty plan is always feasible
        remaining = list(eligible)  # already sorted by stop key
        while remaining:
            choice: tuple[tuple[int, int, int, str], int, tuple[int, int]] | None = None
            for u in remaining:
                best = second = INFINITY
                best_at: tuple[int, int] | None = None
                for d, p in self._positions(plan):
                    key = self.evaluate(_insert(plan, d, p, (u,)))
                    if key is None:
                        continue
                    cost = (
                        (key[3] - current[3])
                        + (key[4] - current[4])
                        + penalty * (key[2] - current[2])
                    )
                    if cost < best:
                        second, best, best_at = best, cost, (d, p)
                    elif cost < second:
                        second = cost
                if best_at is None:
                    continue
                rank = (0 if inst.high[u] else 1, best - second, best, inst.keys[u])
                if choice is None or rank < choice[0]:
                    choice = (rank, u, best_at)
            if choice is None:
                break
            _, u, (d, p) = choice
            plan = _insert(plan, d, p, (u,))
            current = self.evaluate(plan)
            assert current is not None
            remaining.remove(u)
        return plan

    # ------------------------------------------------------------------ local search (§7.3)

    def _unscheduled(self, plan: Plan, eligible: list[int]) -> list[int]:
        placed = {i for seq in plan for i in seq}
        return [u for u in eligible if u not in placed]  # keeps stop-key order

    def _insert_unscheduled(self, plan: Plan, unscheduled: list[int]) -> Iterator[Plan]:
        for u in unscheduled:
            for d, p in self._positions(plan):
                yield _insert(plan, d, p, (u,))

    def _replace(self, plan: Plan, unscheduled: list[int]) -> Iterator[Plan]:
        high = self.inst.high
        for h in unscheduled:
            if not high[h]:
                continue
            for d, seq in enumerate(plan):
                for k, m in enumerate(seq):
                    if high[m]:
                        continue
                    reduced = _remove(plan, d, k)
                    for d2, p2 in self._positions(reduced):
                        yield _insert(reduced, d2, p2, (h,))

    def _relocate(self, plan: Plan, unscheduled: list[int]) -> Iterator[Plan]:
        for d, seq in enumerate(plan):
            for k, u in enumerate(seq):
                reduced = _remove(plan, d, k)
                for d2, p2 in self._positions(reduced):
                    if d2 == d and p2 == k:
                        continue
                    yield _insert(reduced, d2, p2, (u,))

    def _swap(self, plan: Plan, unscheduled: list[int]) -> Iterator[Plan]:
        slots = [(d, k) for d, seq in enumerate(plan) for k in range(len(seq))]
        for a, (d1, k1) in enumerate(slots):
            for d2, k2 in slots[a + 1 :]:
                if d2 == d1:
                    continue
                first, second = plan[d1][k1], plan[d2][k2]
                seq1 = plan[d1][:k1] + (second,) + plan[d1][k1 + 1 :]
                seq2 = plan[d2][:k2] + (first,) + plan[d2][k2 + 1 :]
                swapped = list(plan)
                swapped[d1], swapped[d2] = seq1, seq2
                yield tuple(swapped)

    def _two_opt(self, plan: Plan, unscheduled: list[int]) -> Iterator[Plan]:
        for d, seq in enumerate(plan):
            for i in range(len(seq)):
                for j in range(i + 1, len(seq)):
                    reversed_seq = seq[:i] + seq[i : j + 1][::-1] + seq[j + 1 :]
                    yield plan[:d] + (reversed_seq,) + plan[d + 1 :]

    def _or_opt(self, plan: Plan, unscheduled: list[int]) -> Iterator[Plan]:
        for length in (2, 3):
            for d, seq in enumerate(plan):
                for i in range(len(seq) - length + 1):
                    segment = seq[i : i + length]
                    reduced = _remove(plan, d, i, length)
                    for d2, p2 in self._positions(reduced):
                        if d2 == d and p2 == i:
                            continue
                        yield _insert(reduced, d2, p2, segment)

    def _day_swap(self, plan: Plan, unscheduled: list[int]) -> Iterator[Plan]:
        """Exchange the whole sequences of two days (regret2-lns-1.0): a day's weekday decides
        its verified hours, and in TOURING the day order decides where each day starts."""
        for a in range(len(plan)):
            for b in range(a + 1, len(plan)):
                if not plan[a] and not plan[b]:
                    continue
                swapped = list(plan)
                swapped[a], swapped[b] = plan[b], plan[a]
                yield tuple(swapped)

    # ------------------------------------------------------------------ regret2-lns-1.0 (§7.7)

    def regret_insert(self, plan: Plan, items: list[int]) -> tuple[Plan, Key]:
        """Regret-2 insertion of ``items`` into a feasible ``plan`` (same rules as §7.2).

        Insertion costs are cached per stop and day. In ``BASE_CAMP`` days are independent, so
        after an insertion only that day's costs are recomputed; in ``TOURING`` every day can
        change (start positions move), so all are recomputed. The result equals uncached
        regret-2 insertion; only the number of evaluations is lower.
        """
        inst = self.inst
        penalty = self.config.outside_penalty
        current = self.evaluate(plan)
        assert current is not None
        days = inst.available_days
        remaining = sorted(items, key=lambda i: inst.keys[i])
        costs: dict[int, dict[int, list[int | None]]] = {u: {} for u in remaining}
        dirty = days
        while remaining:
            for u in remaining:
                for d in dirty:
                    row: list[int | None] = []
                    for p in range(len(plan[d]) + 1):
                        key = self.evaluate(_insert(plan, d, p, (u,)))
                        row.append(
                            None
                            if key is None
                            else (key[3] - current[3]) + (key[4] - current[4]) + penalty * (key[2] - current[2])
                        )
                    costs[u][d] = row
            choice: tuple[tuple[int, int, int, str], int, tuple[int, int]] | None = None
            for u in remaining:
                best = second = INFINITY
                best_at: tuple[int, int] | None = None
                for d in days:
                    for p, cost in enumerate(costs[u][d]):
                        if cost is None:
                            continue
                        if cost < best:
                            second, best, best_at = best, cost, (d, p)
                        elif cost < second:
                            second = cost
                if best_at is None:
                    continue
                rank = (0 if inst.high[u] else 1, best - second, best, inst.keys[u])
                if choice is None or rank < choice[0]:
                    choice = (rank, u, best_at)
            if choice is None:
                break
            _, u, (d, p) = choice
            plan = _insert(plan, d, p, (u,))
            current = self.evaluate(plan)
            assert current is not None
            remaining.remove(u)
            del costs[u]
            dirty = [d] if inst.base_camp else days
        return plan, current

    def improve_until_budget(self, plan: Plan, current: Key, eligible: list[int]) -> tuple[Plan, Key]:
        """Local search (§7.3 moves in ``config.move_order``) from ``plan`` (objective key
        ``current``) that stops at the budget and then returns the best plan it reached, never
        a worse one."""
        moves = {
            MOVE_INSERT_UNSCHEDULED: self._insert_unscheduled,
            MOVE_REPLACE: self._replace,
            MOVE_RELOCATE: self._relocate,
            MOVE_SWAP: self._swap,
            MOVE_TWO_OPT: self._two_opt,
            MOVE_OR_OPT: self._or_opt,
            MOVE_DAY_SWAP: self._day_swap,
        }
        try:
            while True:
                unscheduled = self._unscheduled(plan, eligible)
                improved = False
                for move in self.config.move_order:
                    for candidate in moves[move](plan, unscheduled):
                        key = self.evaluate(candidate)
                        if key is not None and self._better(key, candidate, current, plan):
                            plan, current, improved = candidate, key, True
                            break
                    if improved:
                        break
                if not improved:
                    return plan, current
        except _BudgetExhausted:
            self.budget_exhausted = True
            return plan, current

    def _destroy_sets(self, plan: Plan) -> Iterator[tuple[tuple[int, int], ...]]:
        """Every set of 1 … destroy_max_stops scheduled slots, smallest sets first, each in
        (day, position) order."""
        slots = [(d, k) for d, seq in enumerate(plan) for k in range(len(seq))]
        for size in range(1, self.config.destroy_max_stops + 1):
            yield from itertools.combinations(slots, size)

    def _enumeration_size(self, partial: Plan, item_count: int) -> int:
        """Upper estimate of the evaluations an exact repair of ``item_count`` stops needs."""
        positions = sum(len(seq) for seq in partial) + len(self.inst.available_days)
        total = step = 1
        for j in range(item_count):
            step *= positions + j + 1
            total += step
        return total

    def _exact_repair(self, partial: Plan, partial_key: Key, items: list[int]) -> tuple[Plan, Key]:
        """Best plan reachable by inserting any subset of ``items`` at any positions.

        Enumerates insertion sequences depth first. Intermediate plans are not pruned when
        infeasible: with a missing or long direct leg, ``[a]`` alone can be infeasible while
        ``[b, a]`` is feasible (H-7; no triangle inequality, §5.3)."""
        ordered = sorted(items, key=lambda i: self.inst.keys[i])
        best: list = [partial, partial_key]

        def extend(plan: Plan, index: int) -> None:
            if index == len(ordered):
                return
            extend(plan, index + 1)  # leave this stop out
            for d, p in self._positions(plan):
                candidate = _insert(plan, d, p, (ordered[index],))
                key = self.evaluate(candidate)
                if key is not None and self._better(key, candidate, best[1], best[0]):
                    best[0], best[1] = candidate, key
                extend(candidate, index + 1)

        extend(partial, 0)
        return best[0], best[1]

    def destroy_and_repair(self, best: Plan, best_key: Key, eligible: list[int]) -> Plan:
        """Deterministic large neighbourhood search around the incumbent (§7.7).

        For each destroy set (in a fixed order): remove those stops; if what remains is still
        feasible, re-insert them together with every unscheduled stop — exactly when the
        enumeration is small, otherwise by regret-2 insertion — and run local search. A result
        replaces the incumbent only if it is strictly better; the enumeration then restarts
        from the new incumbent. Stops when a full enumeration finds nothing better or the
        budget is spent. The incumbent is never discarded.
        """
        cap = self.config.exact_repair_cap
        try:
            while True:
                unscheduled = self._unscheduled(best, eligible)
                improved = False
                for destroy in self._destroy_sets(best):
                    partial = best
                    for d, k in sorted(destroy, reverse=True):
                        partial = _remove(partial, d, k)
                    partial_key = self.evaluate(partial)
                    if partial_key is None:
                        continue  # TOURING: removing stops can move later days' start points
                    items = [best[d][k] for d, k in destroy] + unscheduled
                    if self._enumeration_size(partial, len(items)) <= cap:
                        repaired, repaired_key = self._exact_repair(partial, partial_key, items)
                    else:
                        repaired, repaired_key = self.regret_insert(partial, items)
                    candidate, key = self.improve_until_budget(repaired, repaired_key, eligible)
                    if self._better(key, candidate, best_key, best):
                        best, best_key, improved = candidate, key, True
                    if self.budget_exhausted:
                        return best
                    if improved:
                        break
                if not improved:
                    return best
        except _BudgetExhausted:
            self.budget_exhausted = True
            return best

    def improve(self, plan: Plan, eligible: list[int]) -> Plan:
        moves = {
            MOVE_INSERT_UNSCHEDULED: self._insert_unscheduled,
            MOVE_REPLACE: self._replace,
            MOVE_RELOCATE: self._relocate,
            MOVE_SWAP: self._swap,
            MOVE_TWO_OPT: self._two_opt,
            MOVE_OR_OPT: self._or_opt,
            MOVE_DAY_SWAP: self._day_swap,
        }
        current = self.evaluate(plan)
        assert current is not None
        budget = self.config.evaluation_budget
        while True:
            unscheduled = self._unscheduled(plan, eligible)
            improved = False
            for move in self.config.move_order:
                for candidate in moves[move](plan, unscheduled):
                    if self.evaluations >= budget:
                        self.budget_exhausted = True
                        return plan
                    key = self.evaluate(candidate)
                    if key is not None and self._better(key, candidate, current, plan):
                        plan, current, improved = candidate, key, True
                        break
                if improved:
                    break  # first strictly improving move is applied; the pass restarts
            if not improved:
                return plan


def _lns_search(search: _Search, eligible: list[int], start: Plan | None = None) -> Plan:
    """The regret2-lns search (§7.7) within one evaluation budget: regret-2 insertion into an
    empty plan (or the given feasible ``start``), local search, then destroy-and-repair."""
    if start is None:
        best, best_key = search.regret_insert(tuple(() for _ in search.inst.day_numbers), eligible)
    else:
        start_key = search.evaluate(start)
        assert start_key is not None
        best, best_key = start, start_key
    search.limited = True
    best, best_key = search.improve_until_budget(best, best_key, eligible)
    if not search.budget_exhausted:
        best = search.destroy_and_repair(best, best_key, eligible)
    search.limited = False
    return best


def _safeguard(
    request: PlanRequest,
    config: PlannerConfig,
    inst: Instance,
    search: _Search,
    best: Plan,
    eligible: list[int],
    is_cancelled: Callable[[], bool] | None,
) -> Plan:
    """regret2-lns-1.1 (§7.8): never return a plan worse, under the workload-aware objective,
    than the regret2-lns-1.0 plan for the same request.

    Runs the unchanged travel-only search exactly as ``regret2-lns-1.0`` does (same pre-check
    evaluations, same budget, so the same plan). If that plan is strictly better under the
    ``regret2-lns-1.1`` objective, the workload-aware search continues from it with a fresh
    budget. Evaluations of these searches are added to the plan metrics.
    """
    travel_inst = Instance(request, config, workload=False)
    travel = _Search(travel_inst, config, is_cancelled)
    precheck(travel_inst, travel.round_trip_fits, exclude_too_far=False)
    reference = _lns_search(travel, eligible)
    search.extra_evaluations += travel.evaluations
    search.extra_budget_exhausted = travel.budget_exhausted
    best_key = search.key_of(best)
    reference_key = search.key_of(reference)
    assert best_key is not None and reference_key is not None
    if not search._better(reference_key, reference, best_key, best):
        return best
    polish = _Search(inst, config, is_cancelled)
    improved = _lns_search(polish, eligible, start=reference)
    search.extra_evaluations += polish.evaluations
    search.extra_budget_exhausted = search.extra_budget_exhausted or polish.budget_exhausted
    return improved


def plan(
    request: PlanRequest,
    config: PlannerConfig = DEFAULT_CONFIG,
    *,
    is_cancelled: Callable[[], bool] | None = None,
) -> PlanResult:
    """Generate an itinerary plan (ITINERARY_ENGINE §7.6, stages pre-check → final pass).

    Returns the deterministic result for this input and configuration, or raises
    ``PlannerAborted`` (safety abort) or ``InvalidPlanRequest``. There is no third outcome.
    """
    validate_request(request)
    inst = Instance(request, config)
    search = _Search(inst, config, is_cancelled)
    keys = inst.keys
    if config.is_legacy:
        reasons = precheck(inst, search.round_trip_fits)
        eligible = sorted((i for i in range(1, inst.n + 1) if i not in reasons), key=lambda i: keys[i])
        best = search.construct(eligible)
        best = search.improve(best, eligible)
    else:
        reasons = precheck(inst, search.round_trip_fits, exclude_too_far=False)
        eligible = sorted((i for i in range(1, inst.n + 1) if i not in reasons), key=lambda i: keys[i])
        best = _lns_search(search, eligible)
        if inst.overload_weight:
            best = _safeguard(request, config, inst, search, best, eligible, is_cancelled)
    search._poll()
    result = scheduler.run_schedule(inst, best)

    placed = {i for seq in best for i in seq}
    if not config.is_legacy:
        # TOO_FAR_FOR_DAY is a description of an unscheduled stop here, not a pre-search
        # exclusion (§7.7): its start → stop → start round trip fits no day. Labelling only;
        # these Scheduler calls are not part of the search budget.
        left = [i for i in range(1, inst.n + 1) if i not in placed and i not in reasons]
        too_far = round_trip_misfits(
            inst, lambda d, i: scheduler.simulate_day(inst, d, 0, (i,))[0]
        )
        for i in left:
            if i in too_far:
                reasons[i] = UnscheduledReason.TOO_FAR_FOR_DAY
    unscheduled = tuple(
        UnscheduledStop(
            keys[i], inst.destination_ids[i], reasons.get(i, UnscheduledReason.INSUFFICIENT_TIME)
        )
        for i in range(1, inst.n + 1)
        if i not in placed
    )
    m = result.metrics
    metrics = PlanMetrics(
        scheduled_high=m.scheduled_high,
        scheduled_normal=m.scheduled_normal,
        outside_listed_hours=m.outside_listed_hours,
        travel_min=m.travel_min,
        wait_min=m.wait_min,
        estimated_legs=m.estimated_legs,
        evaluations_used=search.evaluations + search.extra_evaluations,
        budget_exhausted=search.budget_exhausted or search.extra_budget_exhausted,
    )
    return PlanResult(
        days=result.days,
        unscheduled=unscheduled,
        metrics=metrics,
        algorithm_version=config.algorithm_version,
        feasibility_status=result.feasibility_status,
    )
