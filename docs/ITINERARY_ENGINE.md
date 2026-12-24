# Itinerary Engine — Kerala Explorer

| Item | Value |
|---|---|
| Document status | Draft — Phase 0 final (consolidated) |
| Implements | FR-050 – FR-057, FR-063, NFR-008, NFR-009, NFR-015, NFR-018, NFR-022 |
| Planned module | `backend/app/planner/` (pure Python, no I/O) |
| Initial algorithm ID | `regret2-ls-1.0`, stored with a configuration fingerprint (§7.4) |
| Current algorithm ID | `regret2-lns-1.2` (known weekly closures, §7.9); `regret2-lns-1.1` (workload-aware revision, §7.8), `regret2-lns-1.0` (§7.7) and `regret2-ls-1.0` stay selectable with their recorded results |
| Related | [PRODUCT_REQUIREMENTS.md](PRODUCT_REQUIREMENTS.md), [TECHNICAL_DESIGN.md](TECHNICAL_DESIGN.md), [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md) |

---

## 1. Two distinct problems

| | **Route optimisation** | **Itinerary scheduling** |
|---|---|---|
| Question | In what *order* should places be visited to reduce travel? | On which *day* and at what *clock time* does each visit happen, and is it allowed? |
| Inputs | Travel-time matrix | Order + visit durations + opening hours + daily windows |
| Output | A sequence | Departure / arrival / wait / start / leave times, violations |
| Analogue | Travelling salesman problem | Time-window feasibility check |
| Complexity | NP-hard in general | Linear in the number of stops for a fixed order |

In code:

- **Scheduler** — deterministic simulation. Given stops assigned to days in a fixed order, it computes all times and every constraint violation. It is used alone when the user edits an itinerary (FR-063).
- **Optimiser** — searches over day assignments and orders, using the Scheduler as its feasibility oracle and objective evaluator.

---

## 2. Problem definition

Given:

- trip days *d* = 1 … *D* (*D* ≤ 14), each with a window [*s_d*, *e_d*] and weekday *w_d*;
- a start location *o*;
- requested destinations *N* (|*N*| ≤ 20), each with priority (HIGH/NORMAL), visit duration *v_i*, opening-hours status and, if listed, opening intervals per weekday;
- travel time *t(a, b)*, raw drive time and distance for all ordered pairs among {*o*} ∪ *N*, each marked `OSRM` or `ESTIMATED`, with a `route_exists` flag (newly computed legs never carry the legacy `ROUTES_API`, which can appear only in itineraries stored before Phase 1.5; whether edits reuse such legs is decided in Phase 1.6, §7.5);
- trip style (`BASE_CAMP` / `TOURING`) and pace;

find for each day an ordered sequence of distinct destinations satisfying the hard constraints (§3.1) that is best under the lexicographic objective (§3.3). Destinations not placed are returned with a reason.

This is a **Team Orienteering Problem with multiple Time Windows (TOPTW)**: days are time-budgeted tours, visits have service times and windows, not every visit must be made. In `TOURING` mode the tours are chained (day *d+1* starts where day *d* ended). TOPTW is NP-hard, so a heuristic is used and **optimality is never claimed** (NFR-022).

---

## 3. Constraints and objective

### 3.1 Hard constraints (never violated in generated itineraries)

| ID | Constraint |
|---|---|
| H-1 | Each destination is visited at most once. |
| H-2 | Departure from the day's start point is not before the effective day start *s_d′* (§7.1; equals *s_d* except possibly on day 1 when the trip starts today). |
| H-3 | The day's finish — departure from the last stop (`TOURING`) or arrival back at *o* (`BASE_CAMP`) — is not after *e_d*. |
| H-4 | `VERIFIED` hours: each visit lies entirely within one opening interval of that weekday; a verified weekday with no interval is closed. |
| H-5 | A wait at a stop (arriving before opening) may not exceed `MAX_WAIT_MINUTES` (default 60). Waiting *before the first leg* is not a wait: the traveller simply leaves the start point later (§7.1). |
| H-6 | `TOURING`: day 1 starts at *o*; day *d* > 1 starts at the last stop of the nearest preceding day that has stops, otherwise *o*. `BASE_CAMP`: every day starts and ends at *o*. |
| H-7 | Legs with `route_exists = false` cannot be used. |

### 3.2 Soft constraints (issues only)

| ID | Rule | Issue |
|---|---|---|
| S-1 | `UNVERIFIED` hours are provisional: listed periods are honoured where possible; otherwise the visit is placed at arrival and flagged. A weekday with no listed period is **not** treated as closed: the visit is placed at arrival with only `HOURS_UNVERIFIED` (no `OUTSIDE_LISTED_HOURS`, no penalty). | `OUTSIDE_LISTED_HOURS` |
| S-2 | Data-quality flags. | `HOURS_UNVERIFIED`, `HOURS_UNKNOWN`, `VISIT_DURATION_DEFAULTED`, `TRAVEL_TIME_ESTIMATED` |

### 3.3 Objective (lexicographic)

1. Maximise scheduled HIGH stops.
2. Maximise scheduled NORMAL stops.
3. Minimise `OUTSIDE_LISTED_HOURS` occurrences (without this level the optimiser would be indifferent to unverified hours).
4. Minimise total planned travel minutes (including `BASE_CAMP` return legs).
5. Minimise total waiting minutes.
6. Tie-break: lexicographically smallest list of `(day, sequence, destination_id)`.

In `regret2-ls-1.0` and `regret2-lns-1.0`, day-load balance is deliberately **not** an objective. Travel minutes are almost never exactly equal, so a balance level placed after them would never decide anything. Since `regret2-lns-1.1`, level 4 adds a soft daily-overload cost to travel (§7.8). It is not a separate level, and it never outranks levels 1–3.

---

## 4. Inputs and outputs

### 4.1 Planner input

```text
PlanRequest
  days:     [ {day_number, weekday, start_min, end_min} ]        # minutes since 00:00 IST; day 1 already adjusted for "today"
  stops:    [ {stop_key, destination_id, priority, visit_min, duration_defaulted,
               hours_status, intervals_by_weekday} ]
  matrix:   travel_min[i][j], drive_min[i][j], distance_m[i][j], exists[i][j], source[i][j]   # index 0 = start
  settings: trip_style, max_wait_min, evaluation_budget
  pace:     RELAXED | MODERATE | PACKED | none                    # selects the comfortable daily target (§7.8); none → no workload term
  cancel:   is_cancelled() → bool                                  # safety-abort hook only (§7.4); never affects a returned result
```

All planner times are **integer minutes since midnight**. The planner never reads the clock, the environment or random sources: "now" is applied by the itinerary service before the request is built, and the matrix already contains buffered integer minutes.

### 4.2 Planner output

```text
PlanResult
  days:        [ {day_number, departure_min, sequence: [ScheduledStop], return_leg?, finish_min, issues} ]
  unscheduled: [ {stop_key, reason} ]
  metrics:     {scheduled_high, scheduled_normal, outside_listed_hours, travel_min, wait_min,
                evaluations_used, budget_exhausted}
  algorithm_version: "regret2-ls-1.0+<config fingerprint>"        # §7.4
ScheduledStop: stop_key, arrival_min, wait_min, visit_start_min, departure_min, visit_min,
               leg_travel_min, leg_drive_min, leg_distance_m, leg_source, issues
```

### 4.3 Unscheduled reasons

| Code | Meaning | Detected |
|---|---|---|
| `CLOSED_ON_ALL_TRIP_DAYS` | `VERIFIED` hours show the destination closed on every trip weekday. From `regret2-lns-1.2`, also when every trip day falls on one of the destination's known weekly closures (§7.9), whatever its hours status. | Pre-check |
| `VISIT_LONGER_THAN_OPENING` | Open on some trip day, but no opening interval overlapping a day window is long enough for the visit. | Pre-check |
| `VISIT_LONGER_THAN_DAY` | Visit duration exceeds every day window. | Pre-check |
| `UNREACHABLE` | No road route to the destination from any other point. | Pre-check |
| `TOO_FAR_FOR_DAY` | `BASE_CAMP` only: start → destination → start plus the visit fits in no day. | Pre-check (`regret2-ls-1.0`); after search (`regret2-lns-1.0` and later, §7.7) |
| `INSUFFICIENT_TIME` | Individually feasible, but no capacity remained once other stops were placed. | After search |

### 4.4 Issue codes

| Code | Severity | Level | Notes |
|---|---|---|---|
| `WAITED_FOR_OPENING` | INFO | stop | Wait ≤ `MAX_WAIT_MINUTES`. |
| `VISIT_DURATION_DEFAULTED` | INFO | stop | |
| `VISIT_DURATION_CAPPED` | INFO | stop | The pace-adjusted duration exceeded the 600-minute stored maximum and was capped (§5.1). Added by the service to scheduled stops; never with a user override. |
| `DAY_ALREADY_ENDED` | INFO | day | Day 1 of a trip starting today has < 60 minutes left. |
| `HOURS_UNVERIFIED` | WARNING | stop | |
| `HOURS_UNKNOWN` | WARNING | stop | |
| `OUTSIDE_LISTED_HOURS` | WARNING | stop | Unverified hours listed for that weekday not met. Never raised for a weekday without listed periods. |
| `TRAVEL_TIME_ESTIMATED` | WARNING | stop / day (return leg) | |
| `DESTINATION_INACTIVE` | WARNING | stop | Destination deactivated after the itinerary was created (added by the service). |
| `CLOSED_ON_DAY` | VIOLATION | stop | Edits only. From `regret2-lns-1.2`, also raised for a stop on one of its known closed weekdays (§7.9), whatever the hours status. |
| `CLOSES_BEFORE_VISIT_ENDS` | VIOLATION | stop | Edits only. |
| `WAIT_TOO_LONG` | VIOLATION | stop | Edits only. |
| `NO_ROUTE` | VIOLATION | stop / day | Edits only. |
| `DAY_WINDOW_EXCEEDED` | VIOLATION | day | Edits only. |

`feasibility_status` = `INFEASIBLE` if any VIOLATION, else `FEASIBLE_WITH_WARNINGS` if any WARNING, else `FEASIBLE`.

---

## 5. Pre-processing

### 5.1 Visit duration

`visit_min = round_to_5(base × pace_factor)`; `base` = curated `typical_visit_minutes` or primary-category default; `pace_factor` RELAXED 1.25, MODERATE 1.00, PACKED 0.85. A user override replaces the result exactly. Factors are tunable assumptions (DEVELOPMENT_PLAN A-08). *Phase 7:* the itinerary service caps the result at 600 minutes, the stored maximum (TECHNICAL_DESIGN §B4.10 `visit_minutes` CHECK 10–600); this affects only curated durations of 482 minutes or more at `RELAXED` pace (481 rounds to exactly 600), and the capped value is not the curated duration. The 600-minute limit is kept (owner decision, 8 December 2026). When the cap changes the result, the scheduled stop carries `VISIT_DURATION_CAPPED` (INFO, §4.4), recalculated on every generation and schedule save; a user override is used exactly and is never capped. The planner itself is unchanged.

### 5.2 Travel time and the 1.15 buffer

`travel_min = ceil(drive_min × BUFFER_FACTOR) + TRANSITION_MIN[pace]`, with `BUFFER_FACTOR` = 1.15 and `TRANSITION_MIN` = 20 / 15 / 10 minutes (RELAXED / MODERATE / PACKED) for parking and walking to the entrance.

**Evaluation of the buffer.**

| Aspect | Assessment |
|---|---|
| Purpose | OSRM car-profile durations use static per-road-class speeds and include no traffic; the buffer adds margin for congestion. |
| Shape | Multiplicative buffer scales with leg length (≈ +27 min on a 3-hour leg); the fixed transition dominates short urban legs (a 5-minute drive becomes 21 minutes at MODERATE pace). The combination is reasonable. |
| Evidence | **None yet.** 1.15 is an engineering placeholder, not a measured value. OSRM's static speeds (e.g. motorway 90, primary 65, tertiary 40 km/h in the bundled car profile) are likely optimistic for Kerala roads. |
| Calibration (deferred to Phase 1.6) | The Phase 0 method compared Google traffic-aware and traffic-unaware durations and is no longer available. The calibration reference and method are decided in Phase 1.6 (DEVELOPMENT_PLAN Q-17). |
| Configuration | `TRAVEL_TIME_BUFFER_FACTOR` environment setting; recorded with each itinerary's `algorithm_version` change if the default changes. |

### 5.3 Fallback estimator

A pair has no OSRM value, and the estimator is used, in these cases:

- routing is disabled (`ROUTING_ENABLED=false`);
- OSRM is unavailable (connect error, timeout or reset);
- the OSRM response is invalid (HTTP status other than 200, `code` ≠ `Ok`, or failed validation); this makes every leg of the call estimated;
- either endpoint snaps more than `ROUTING_MAX_SNAP_METERS` (default 500 m) from the road network; this affects only the legs touching that point.

`drive_min = ceil(haversine_km × CIRCUITY / AVG_SPEED_KMH × 60)`, defaults `CIRCUITY` = 1.4, `AVG_SPEED_KMH` = 35; distance in metres = `haversine_km × CIRCUITY × 1000`, rounded half-up; `route_exists` assumed true; source `ESTIMATED`. The same buffer and transition are then applied as for OSRM values.

| Aspect | Assessment |
|---|---|
| Strength | Free, instant, deterministic; lets development and tests run with no OSRM instance or Docker (NFR-016). |
| Weakness | Straight lines across Vembanad lake, the Kochi islands, backwater channels and ghat roads can underestimate road distance badly; circuity may exceed 2 on such pairs. It cannot detect unreachable pairs. |
| Mitigation | Every estimated leg is flagged; `totals.estimated_legs` is returned and the app shows a banner suggesting a new generation later. Phase 1.6 calibrates `CIRCUITY` and `AVG_SPEED_KMH` for the curated dataset (reference and method decided then, DEVELOPMENT_PLAN Q-17); if errors are large near water, a per-district circuity table is the next step. |
| Mixed matrices | A matrix may mix real and estimated legs. This is accepted; the planner does not assume the triangle inequality. |

**Estimator-only operation until Phase 6** (owner decision, 5 December 2026; DEVELOPMENT_PLAN Phase 7). OSRM integration (Phase 6) is deferred, and the itinerary API is built without it, so every leg of every itinerary is produced by this estimator and carries `ESTIMATED`. These values are straight-line approximations with a fixed circuity factor and average speed; they are **not road travel durations** and are never described as such. They remain labelled as estimates throughout (`TRAVEL_TIME_ESTIMATED`, `totals.estimated_legs`, the "Est." badges and the estimated-legs banner), and the Weakness above applies to every plan. Road travel durations, required by PRODUCT_REQUIREMENTS FR-051 for the MVP, arrive only with Phase 6. Nothing in the planner, its configuration or its benchmark results changes.

### 5.4 Feasibility pre-check (travel-independent)

For each stop, without considering other stops:

*From `regret2-lns-1.2`* (§7.9) a rule comes first: if every available trip day falls on one of the stop's known closed weekdays → `CLOSED_ON_ALL_TRIP_DAYS`, whatever the hours status. Otherwise rules 1 and 4 consider only the days on which the stop is not known to be closed.

1. If `VERIFIED`: for every trip day, intersect each opening interval with the day window; if no intersection is ≥ `visit_min` on any day → `CLOSED_ON_ALL_TRIP_DAYS` (no intervals at all) or `VISIT_LONGER_THAN_OPENING`.
2. Otherwise, if `visit_min` exceeds every day window → `VISIT_LONGER_THAN_DAY`.
3. If `exists[j][i]` is false for every other point *j* → `UNREACHABLE`.
4. `BASE_CAMP` only: if start → stop → start plus `visit_min` fits in no day window (respecting verified hours) → `TOO_FAR_FOR_DAY`. *Since `regret2-lns-1.0` this rule no longer excludes a stop before the search (§7.7): when a direct leg is missing (H-7) or the matrix breaks the triangle inequality (§5.3), the stop may still be reached via another stop. It is applied after the search, as the reason for a stop left unscheduled.*

`TOURING` travel feasibility cannot be pre-checked per stop (each day's start depends on earlier days), so it is left to the search.

---

## 6. Candidate algorithms

| # | Approach | Complexity (n stops, D days) | Strengths | Weaknesses | Verdict |
|---|---|---|---|---|---|
| A | Nearest neighbour | O(n²) | Trivial | Ignores time windows and priorities; myopic; strands distant stops | Rejected; benchmark baseline only |
| B | Greedy sequential day filling | O(D·n²) | Simple, respects windows | Early days take convenient stops; cannot revisit earlier days | Benchmark baseline only |
| C | Time-window-aware cheapest insertion | O(n²(n + D)) Scheduler calls in the worst case | Considers all days; handles windows; deterministic | Leaves hard-to-place stops until no slot remains | Basis |
| C′ | **Regret-2 insertion** | Same as C | Places constrained (narrow hours, remote) stops early | Slight extra bookkeeping | **Recommended construction** |
| D | **Deterministic local search** (relocate, swap, 2-opt, or-opt, replace) | ≈ 2,500 Scheduler calls per pass at n = 20, D = 14 | Large gains for little code; explainable | Stops at a local optimum | **Recommended improvement** |
| E | Metaheuristics (ILS, simulated annealing, tabu) | Tunable | Better quality on hard instances | Seeding, tuning, harder to explain and test | Future, if benchmarks justify |
| F | Exact (MILP, DP, branch-and-price) | Exponential worst case | Proven optimum | Solver dependency; complex model; unbounded runtime | Brute force used only in tests (§11.3) |
| G | Google OR-Tools routing | Solver-managed | Mature VRPTW heuristics; optional nodes; multiple windows | Large dependency; `TOURING` chaining and lexicographic levels need workarounds; still heuristic | Evaluate later behind the same `Optimiser` interface |

---

## 7. Recommended approach: `regret2-ls-1.0`

Regret-2 insertion followed by deterministic local search; every candidate is checked by the Scheduler, so there is exactly one definition of "valid". No new dependency.

### 7.1 Scheduler (fixed order → times)

For each day *d*:

```text
s' = effective start of day d                     # day 1 today: max(s_1, ceil5(now_IST)); if e_1 - s' < 60 → empty day, DAY_ALREADY_ENDED
pos = start point of day d (H-6)
if day has stops:
    first = sequence[0]; leg = travel_min[pos][first]          # NO_ROUTE if not exists
    x = earliest feasible visit start for `first` at or after s' + leg     # interval search below
    departure = x - leg                            # leave the start point later instead of waiting on site
    arrival = x ; wait = 0
    t = x + visit_min(first) ; pos = first
for each remaining stop i (sequence[1:]):
    if not exists[pos][i]: NO_ROUTE
    arrival = t + travel_min[pos][i]
    x = earliest feasible visit start ≥ arrival:
        w_d is a known closed weekday (regret2-lns-1.2, §7.9) → CLOSED_ON_DAY, whatever the status
        VERIFIED   → first interval I on w_d with max(arrival, I.open) + visit_min ≤ I.close;
                     none → CLOSED_ON_DAY (no interval that day) or CLOSES_BEFORE_VISIT_ENDS
        UNVERIFIED → w_d has listed intervals: same search; if none fits, x = arrival and OUTSIDE_LISTED_HOURS
                     w_d has no listed interval: x = arrival (not closed; HOURS_UNVERIFIED only)
        UNKNOWN / ALWAYS_OPEN → x = arrival      # no closure or availability inferred
    wait = x - arrival ; wait > max_wait → WAIT_TOO_LONG ; wait > 0 → WAITED_FOR_OPENING
    t = x + visit_min ; pos = i
BASE_CAMP: t += travel_min[pos][start] (NO_ROUTE if missing)
t > e_d → DAY_WINDOW_EXCEEDED
```

During **generation** any VIOLATION makes the candidate infeasible; during **editing** violations are recorded and returned.

**Incremental evaluation.** In `BASE_CAMP`, days are independent, so a change to day *d* re-simulates only day *d*. In `TOURING`, a change to day *d* re-simulates day *d* and later days (their start points may move). Unchanged days reuse cached results. This is the main performance lever (§8).

### 7.2 Construction: regret-2 insertion

```text
pre-check (§5.4) → unschedulable stops get reasons
plan = D empty days ; U = remaining stops
while U not empty:
    for u in U:
        for every (day, position): evaluate plan + u with the Scheduler
        keep feasible candidates with scalar cost
            c = Δtravel + Δwait + OUTSIDE_PENALTY × ΔOUTSIDE_LISTED_HOURS     # OUTSIDE_PENALTY = 10,000 min
        best[u], second[u] = two lowest costs (second = +∞ if fewer than two)
    if no u has a feasible candidate: break
    choose u* by: HIGH before NORMAL, then largest regret (second − best), then lowest best, then lowest stop_key
    insert u* at best[u*]; remove from U
leftovers → INSUFFICIENT_TIME
```

Regret needs a scalar difference, hence the scalar cost; the large penalty reproduces objective level 3 inside insertion. Selecting HIGH stops first enforces objective level 1 during construction.

### 7.3 Improvement: local search

Moves are tried in a fixed order; the first strictly improving feasible move (under §3.3) is applied and the pass restarts:

1. **Insert-unscheduled** — retry each unscheduled stop at every position.
2. **Replace** — remove one scheduled NORMAL stop and insert one unscheduled HIGH stop.
3. **Relocate** — move one stop to any other position or day.
4. **Swap** — exchange two stops in different days.
5. **2-opt** — reverse a segment within a day.
6. **Or-opt** — move a segment of 2–3 consecutive stops elsewhere.

### 7.4 Determinism contract, evaluation budget and safety abort

**Contract.** The planner is a pure function:

`PlanResult = plan(PlanRequest, PlannerConfig)`

For the same `PlanRequest` (resolved day windows, stops, integer travel matrix including sources and `route_exists`) and the same `PlannerConfig`, it returns the same `PlanResult` on every run, machine, operating system and CPython 3.13 patch release. The only other possible outcome is the explicit safety abort below, which returns **no** itinerary. There is no third outcome.

**`PlannerConfig`** contains every value that can change a result: algorithm ID, `evaluation_budget`, `MAX_WAIT_MINUTES`, pace factors, transition minutes, `BUFFER_FACTOR`, `OUTSIDE_PENALTY`, the move order, and the estimator constants (because estimates enter the matrix). Its canonical JSON (sorted keys) is hashed with SHA-256; the first 8 hex characters form the config fingerprint stored in `algorithm_version`, e.g. `regret2-ls-1.0+3f9a1b2c`. Two itineraries with the same `algorithm_version` were produced by identical rules.

**What is *not* the same input** (and may therefore legitimately produce a different plan): generating at a different time on the trip's first day (the "today" rule changes day 1's window), different travel durations (for example a new OSRM routing data version, or OSRM being unavailable so estimates are used), changed destination data, or a changed configuration (visible as a different fingerprint).

**Implementation rules** that make the contract hold:

| Rule | Why |
|---|---|
| Integer arithmetic only inside the planner. Floats appear only in the estimator and are rounded to integer minutes before the matrix is built. | No floating-point divergence between platforms inside the search. |
| Every iteration runs over explicitly sorted sequences (stop key, day, position). No iteration over `set`s, and no ordering that depends on string hashing. | Python randomises string hashing per process (`PYTHONHASHSEED`); set order of strings is not stable. |
| No `random`, no clock reads, no environment reads, no threads inside `plan()`. | Inputs fully determine the path. |
| Ties are broken by the explicit rules in §3.3 and §7.2. | No accidental order dependence. |

**Evaluation budget (deterministic limit).** Every Scheduler call increments a counter. Construction always completes (worst case ≈ 4,300 evaluations, §8). Local search stops when a full pass finds no improvement **or** when the counter reaches `evaluation_budget` (default 50,000, set in Phase 5 so the worst case meets the 2-second target). Stopping on a count rather than on time means a slow machine performs exactly the same moves as a fast one, only later. Budget exhaustion is not an error: the result is still the deterministic output for that configuration, and `metrics.budget_exhausted = true` is logged.

**Safety abort (wall-clock).** A time limit exists only to protect the server from a defect such as an unforeseen infinite loop:

| Item | Behaviour |
|---|---|
| Limit | `PLANNER_SAFETY_TIMEOUT_SECONDS`, default 15 — about 7 × the 2-second target, so a correctly configured budget never reaches it. |
| Mechanism | The service passes `is_cancelled()`; the planner polls it between moves. Polling never changes which move is chosen. |
| On abort | `plan()` raises `PlannerAborted`. **No partial, construction-only or alternative itinerary is returned or saved.** |
| API result | `503 PLANNER_TIMEOUT`; nothing persisted; the client may retry or reduce destinations. |
| Logging | ERROR with request ID, input hash, config fingerprint and `evaluations_used`, so the case can be reproduced offline. |
| Treatment | Always a defect: the budget is lowered or the bug fixed; never tuned away silently. |

Consequently, for given inputs and configuration a client either receives *the* deterministic itinerary or an explicit error — never a machine-speed-dependent variant.

Schedule edits (§7.5) run only the Scheduler — no search, no budget, no safety abort.

### 7.5 Edit re-timing (FR-063)

1. Build the submitted sequences; list every leg needed (start/previous → stop, and `BASE_CAMP` return legs).
2. Reuse stored raw values for legs whose endpoints are unchanged (`drive_minutes_from_previous`, `distance_meters_from_previous`, return-leg columns). Legs previously `ESTIMATED` are treated as missing if routing is available, so they can be upgraded.
3. Request missing legs in **one** OSRM Table request: `sources` are the distinct leg origins and `destinations` the distinct leg destinations, with at most 21 distinct locations. The response is validated as a whole (TECHNICAL_DESIGN §A6): if routing is disabled, OSRM is unavailable, or the matrix is incomplete or malformed, the entire call falls back and every requested leg is estimated (§5.3). In a valid response, a leg with an endpoint snapped more than `ROUTING_MAX_SNAP_METERS` from the road network is estimated (§5.3); a `null` cell with both endpoints snapped within `ROUTING_MAX_SNAP_METERS` is an unreachable leg (`route_exists: false`, null duration and distance, source `OSRM`) and is never estimated; every other leg takes the OSRM values (source `OSRM`).
4. Apply the current buffer and pace, run the Scheduler, save.

If retention of route values in itineraries proves not to be permitted (DEVELOPMENT_PLAN Q-03), step 2 is skipped and every leg of the affected days is requested.

**Deferred to Phase 1.6:**
- whether stored legacy `ROUTES_API` legs are reused or re-requested, and how they are displayed (DEVELOPMENT_PLAN Q-20);
- how stored OSRM-derived legs are treated under ODbL (Q-03).

Legacy values are never relabelled as `OSRM`.

### 7.6 Workflow

```mermaid
flowchart TD
    A["Validated request"] --> B["Load destinations,<br/>hours, categories"]
    B --> C["Travel-time matrix<br/>OSRM Table or estimate"]
    C --> D["Pre-processing<br/>visit minutes, buffered travel"]
    D --> E["Pre-check<br/>travel-independent"]
    E -->|"cannot fit"| U["Unscheduled with reason"]
    E --> F["Regret-2 insertion<br/>HIGH first"]
    F --> G["Local search<br/>within evaluation budget"]
    G --> H["Final Scheduler pass<br/>times + issues"]
    H --> I["Persist itinerary"]
    U --> I
```

### 7.7 Revision `regret2-lns-1.0` (Phase 5)

`regret2-ls-1.0` (§7.1–§7.6) was implemented first and measured against the §11.3 targets: 74 of 100 brute-force instances matched the exact objective (target ≥ 95 %), and it scheduled fewer stops than baseline B on 7 of 40 larger instances (target: never). Those results stay recorded (§11.3) and the algorithm stays selectable. The diagnosis of every miss found recurring patterns, not isolated cases:

| Pattern | Misses | Cause |
|---|---|---|
| Unsound pre-check rule 4 | the baseline shortfalls | Baseline B scheduled stops that the pre-check had excluded as `TOO_FAR_FOR_DAY`; in each case a direct leg between the start and the stop was missing, and the stop was reachable via another stop. |
| Insertion blocking | 10 of 26 brute-force misses (fewer stops: 3 HIGH, 7 NORMAL) | A stop placed early — typically a HIGH stop, placed first — occupies the only slot another stop can use. Every case had an improvement that removes one or two stops and re-inserts them together with an unscheduled stop; no single §7.3 move contains it. |
| Coupled stops | 16 of 26 (more travel 14, outside hours 1, wait 1; 12 of them `TOURING`) | In `TOURING`, moving one stop moves every later day's start point. 11 needed two stops rebuilt together, 2 a swap of whole days (different weekdays, different hours), and 3 had no improvement with one or two stops rebuilt. |

Classic single-move neighbourhoods (tail exchange, cross-exchange, reversed or-opt) fixed almost none of the misses; joint rebuilds of one to three stops fixed nearly all. `regret2-lns-1.0` therefore changes four things and keeps everything else (Scheduler, objective, construction rules, §7.3 moves, determinism rules):

1. **Sound pre-check.** Rule 4 is not an exclusion; after the search, an unscheduled `BASE_CAMP` stop whose round trip fits no day gets `TOO_FAR_FOR_DAY`, otherwise `INSUFFICIENT_TIME`. These labelling Scheduler calls are outside the search budget.
2. **Day-swap move** (`DAY_SWAP`, last in the move order): exchange the whole sequences of two days.
3. **Deterministic destroy-and-repair** after local search. Destroy sets are every set of 1 … `destroy_max_stops` (default 3) scheduled stops, smallest first, each in (day, position) order. For each: remove the stops; if what remains is infeasible (possible in `TOURING`), skip; otherwise re-insert the removed stops together with every unscheduled stop — **exactly** (every subset, order and position, intermediate plans not pruned) when the estimated enumeration size is at most `exact_repair_cap` (default 5,000) evaluations, otherwise by regret-2 insertion (§7.2) — then run local search. The result replaces the incumbent only if it is strictly better under §3.3; the enumeration then restarts from the new incumbent. The loop ends when a full enumeration finds nothing better or the budget is spent.
4. **Cached regret insertion.** Insertion costs are cached per stop and day; after an insertion only that day is re-priced in `BASE_CAMP` (days are independent) and every day in `TOURING`. The result is identical to uncached regret-2 insertion; only the evaluation count is lower.

**Determinism and budget.** No randomness: every destroy set, repair and move is enumerated in a fixed order. After construction, every evaluation is checked against `evaluation_budget`; reaching it ends the search and returns the incumbent, so `evaluations_used` never exceeds the budget once construction fits within it. Because the search path does not depend on the budget and the incumbent is only ever replaced by a strictly better plan, a larger budget never gives a worse result (tested). The safety-abort hook, purity rules, fingerprint and the "no third outcome" contract (§7.4) are unchanged. `destroy_max_stops` and `exact_repair_cap` are part of `PlannerConfig` and the fingerprint; the default `algorithm_version` is `regret2-lns-1.0+26392fce` (`regret2-ls-1.0` keeps `regret2-ls-1.0+05f644a3`).

**Parameter choice without tuning to the benchmark.** The exact-repair cap was chosen on a separate hold-out set (200 brute-force instances, seeds 4000–4199, and 60 baseline instances, seeds 5000–5059, same generator), not on the §11.3 corpus. With the development prototype the hold-out gave 95 % exact matches at a cap of 2,000, 96.5 % at 5,000 and 10,000 and 97 % at 20,000, with no baseline shortfall; the smallest value on that plateau, 5,000, was taken. The final implementation (unpruned exact repair) gives 97 % on the hold-out. The §11.3 corpus, its generator and the targets were not changed.

### 7.8 Revision `regret2-lns-1.1` (workload-aware days)

**Problem.** Phase 5 testing on the emulator showed multi-day trips packing most destinations onto Day 1 and leaving later days empty, even with the *Relaxed* pace. The cause is the §3.3 objective of `regret2-lns-1.0`, which has no workload term:

- In `BASE_CAMP`, each used day adds a return leg, so level 4 (travel) rewards putting stops on as few days as possible.
- In `TOURING`, spreading stops usually costs no extra travel, so the tie-break (level 6, earliest day first) decides, and it favours Day 1.
- Pace only scales visit minutes and transition minutes (A-08). It never influenced which day a stop goes on.

`regret2-lns-1.1` adds a soft daily-workload term to level 4. Everything else in `regret2-lns-1.0` stays the same: the Scheduler, the pre-check, levels 1–3, 5 and 6, the moves, destroy-and-repair, exact repair, the determinism rules and the unscheduled reasons.

**Objective.** Levels 1–3, 5 and 6 of §3.3 are unchanged. Level 4 becomes:

```text
level 4 = total travel minutes + Σ over days  overload_cost(day)

workload(day)      = finish_min − departure_min        # 0 for an empty day
overload_cost(day) = overload_weight_percent × max(0, workload(day) − target(pace)) // 100
```

- **Workload** is the Scheduler's `finish_min − departure_min` for the day, in whole minutes: the time from leaving the start point to the end of the day.
  - **Departure** is when the traveller actually leaves the start point. If the first stop opens later, departure is delayed instead of waiting on site (H-5); that delay does not count, because the traveller has not set out. There is therefore never a counted wait before the first stop.
  - **Travel** counts as the matrix's buffered `travel_min`. That figure already includes the buffer and the pace-dependent transition minutes (A-08: 20 / 15 / 10 for `RELAXED` / `MODERATE` / `PACKED`). A *Relaxed* day therefore carries more travel workload than the same legs on a *Packed* day.
  - **Visits** count at their pace-adjusted length.
  - **Waits between stops** count, including a wait for a later stop's opening time.
  - **`BASE_CAMP`**: the day ends on return to the base, so the return leg counts.
  - **`TOURING`**: the day ends when the last visit ends. There is no return leg; the next day's first leg starts from that stop and counts towards the next day.
  - **An empty day**, including a day that has already ended, has workload 0 and costs nothing.
- **Overload cost** is integer arithmetic: `150 × excess // 100`, that is ⌊1.5 × excess⌋, rounded down **separately for each day** before the days are summed. For example, an excess of 1 minute costs 1, 2 minutes cost 3, and 41 minutes cost 61. Because each day is rounded on its own, `BASE_CAMP` days stay independent, and cached regret insertion (§7.7 item 4) stays exact.
- **Comfortable daily targets** come from the trip pace: `RELAXED` 360 min, `MODERATE` 480 min (shown in the app as *Balanced*) and `PACKED` 600 min.
- **Weight.** `overload_weight_percent` is 150. One minute above the target costs as much as 1.5 travel minutes. The search therefore accepts at most 1.5 extra travel minutes for each over-target minute it removes.

**Soft, not hard.** The targets are comfort levels, not limits:

- A day may exceed its target. Day windows and opening hours (§3.2) remain the only hard constraints.
- The term sits below levels 1–3. More HIGH or NORMAL stops and fewer out-of-hours visits always win over a lighter day.
- No stop is left unscheduled because of workload, and there is no new unscheduled reason.
- The term costs nothing for an empty day or for a day at or under its target. Nothing rewards filling free days or spreading out stops for their own sake.
- No rule says one stop per day. Three stops over five days may leave three days free, and nearby stops still share a day when splitting them would add more driving than the overload it removes.

**Where the term applies.**

- One objective function is used throughout the search: regret-2 insertion (cached and uncached), local search, destroy-and-repair, exact repair and the final evaluation.
- The brute-force reference in the tests (`tests/planner_support.py`) applies the same term independently, and the tests check that the two agree.
- The term needs a pace. The itinerary service always passes the trip's pace. A `PlanRequest` without a pace (`pace = None`, for direct planner callers) gives exactly the `regret2-lns-1.0` result.
- `regret2-ls-1.0` and `regret2-lns-1.0` ignore the pace entirely.

**Safeguard against losing higher-priority stops.** The workload term changes the search landscape. A heuristic search can therefore converge on a plan with fewer stops than the travel-only search would have found.

This happened in testing on invariant-corpus seed 12 (`TOURING`, `RELAXED`, 8 stops, 3 days): the plan had 5 scheduled stops, against 6 for `regret2-lns-1.0`.

When the term is active (weight > 0 and a pace is given), `regret2-lns-1.1` therefore runs:

1. its own search;
2. the unchanged `regret2-lns-1.0` travel-only search, with its own budget;
3. if step 2's plan is strictly better under the `regret2-lns-1.1` objective, a further `regret2-lns-1.1` search starting from that plan, with a third budget.

As a result, the plan is never worse than that `regret2-lns-1.0` plan under the `regret2-lns-1.1` objective.

**What the safeguard guarantees**, in the order of the objective:

- it never schedules fewer HIGH stops than the `regret2-lns-1.0` plan;
- when the HIGH counts are equal, it never schedules fewer NORMAL stops.

It does **not** guarantee that the total number of scheduled stops never falls. A plan with one more HIGH stop and two fewer NORMAL stops is better under levels 1–2, as it is for `regret2-lns-1.0` itself, so it can be returned with fewer stops in total.

Two conditions apply:

- **Configuration.** The comparison plan is `regret2-lns-1.0` run with the same search parameters as the configuration in use. With the default configuration it is exactly `plan(request, LNS_1_0_CONFIG)` (tested).
- **Scope.** The guarantee is a property of the code path. The tests check it on every corpus, not exhaustively.

**Budget and determinism.**

**What counts as an evaluation.** Each search keeps its own counter and its own budget. A counted evaluation is one Scheduler evaluation of a whole plan through the search's `evaluate`. This covers:

- regret-2 construction;
- every local-search candidate;
- every destroy-and-repair partial plan;
- every exact-repair and regret-repair candidate;
- in `regret2-ls-1.0` only, the pre-check's round-trip checks.

**What does not count:**

- the safeguard's comparison of the two plans (`key_of`);
- the post-search `TOO_FAR_FOR_DAY` labelling;
- the final Scheduler pass.

The `regret2-lns` pre-check makes no counted evaluations: rule 4 is skipped.

**When the budget applies.** The budget is checked only after each search's starting work, before every later evaluation. Reaching it ends that search and keeps its incumbent. The starting work is not capped:

| Search | Starts from | Uncapped starting work |
|---|---|---|
| 1. `regret2-lns-1.1` main search | an empty plan | regret-2 construction |
| 2. `regret2-lns-1.0` safeguard search | an empty plan | regret-2 construction |
| 3. `regret2-lns-1.1` continuation (only when search 2's plan is strictly better) | search 2's plan | one evaluation of that plan |

**Bound on the total.**

- Each search uses at most `max(evaluation_budget, its starting work)`.
- `evaluations_used` reports the sum.
- With the term active, the total is therefore at most 3 × `evaluation_budget` **when regret-2 construction fits within the budget**. With 20 stops and 14 days, construction needs about 4,300 evaluations, against the default budget of 50,000.
- **Exceeding 3 ×.** With a budget smaller than construction (for example 10 or 500, as in some tests and in API tests that override the configuration), the total can exceed 3 × `evaluation_budget`: each search ends at its construction count.
- With the term off (`regret2-lns-1.0`, or `regret2-lns-1.1` without a pace), only search 1 runs. The bound is then 1 × `evaluation_budget` under the same condition (§7.7).
- The full three-search path at the default budget (3 × 50,000 = 150,000 evaluations) is reached in practice and is timed by a test (§8).

**Flags and aborts.**

- `budget_exhausted` is true if any of the searches reached its budget.
- **Safety abort.** `PlannerAborted` carries only the evaluation count of the search that was running when the abort happened. Evaluations already used by an earlier search are not included, so the count in the abort log (§7.4) can understate the total work. It is diagnostic only: an aborted run returns no plan.
- Every search is deterministic, so the combined result is too. The tests cover repeat runs, hash seeds and a slowed Scheduler.
- "A larger budget never gives a worse result" (§7.7) is tested for each search on its own. It is not claimed for the combined result.

**Calibration.** The mechanism was implemented first, with the weight as a configuration value. Weight 0 reproduces `regret2-lns-1.0` exactly; this is asserted for every scenario. The weight and targets were then chosen by sweeping the values, using offline runs only:

- the scenarios below, in both trip styles;
- the separate hold-out set from §7.7: 200 brute-force instances (seeds 4000–4199) and 60 baseline instances (seeds 5000–5059).

Every instance carries a pace. All travel times come from the straight-line estimator (§5.3). They are estimates, not measured road times.

**Scenario results.** These are synthetic scenarios. Workload is in minutes per day; "–" marks an empty day.

| Scenario | Style, pace | `regret2-lns-1.0` (weight 0) | `regret2-lns-1.1` (weight 1.5) | Travel change | Over-target minutes |
|---|---|---|---|---|---|
| A — 4 stops, 4 days | `BASE_CAMP`, Relaxed | ABDC (694) – – – | A (223) · B (280) · CD (364) · – | 239 → 412 | 334 → 4 |
| A | `TOURING`, Relaxed | CDAB (635) – – – | CD (293) · AB (342) · – · – | 180 → 180 | 275 → 0 |
| B — 5 stops in two clusters, 4 days | `BASE_CAMP`, Balanced | ABC (515) · DE (413) | unchanged | 448 → 448 | 35 → 35 |
| B | `TOURING`, Balanced | EDCA (697) · B (114) | ED (327) · CA (370) · B (114) | 331 → 331 | 217 → 0 |
| C — 3 stops, 5 days | `BASE_CAMP`, Relaxed | ACB (410) | A (161) · BC (314) | 165 → 230 | 50 → 0 |
| C | `TOURING`, Relaxed | ABC (360) | unchanged; 4 days stay free | 115 → 115 | 0 → 0 |
| D — 4 close stops, 2 days | `BASE_CAMP`, Balanced | ACBD (481) | unchanged | 121 → 121 | 1 → 1 |
| D | `BASE_CAMP`, Relaxed | ACBD (601) | AB (331) · CD (328) | 146 → 204 | 241 → 0 |
| E — 4 distant stops, 4 days | `BASE_CAMP`, Balanced | A (594) · B (540) · CD (840) · – | A · B · C · D (594, 540, 484, 620) | 1494 → 1758 | 534 → 318 |
| E | `TOURING`, Balanced | BC (723) · DA (598) | A · D · C · B (357, 310, 288, 393) | 841 → 868 | 361 → 0 |
| F — long visits, restrictive hours | both, Balanced | A · BD · C | unchanged | unchanged | 12 → 12 (`BASE_CAMP`) |
| G — geography should win | `BASE_CAMP`, Balanced | ABC (764) | unchanged (kept together) | 404 → 404 | 284 → 284 |
| H — small extra travel, much lighter days | `BASE_CAMP`, Relaxed | ADBC (688) | AD (373) · BC (369) | 158 → 212 | 328 → 22 |
| H | `TOURING`, Relaxed | ADBC (653) | AD (331) · BC (322) | 123 → 123 | 293 → 0 |

In every scenario, the number of scheduled stops, the waiting time (0) and the unscheduled list are the same at weight 0 and at weight 1.5. In `TOURING`, spreading stops usually costs no travel, so any weight above 0 spreads them.

**Weight sweep on the hold-out set.**

- The baseline columns compare the 60 baseline instances with weight 0.
- The 0.5–3.0 rows were measured before the safeguard was added.
- The 1.5 (final) row is the shipped implementation, with the safeguard.

| Weight | Exact objective matched (brute force, /200) | Instances with fewer stops | Travel change | Over-target change | Extra travel minutes per over-target minute removed |
|---|---|---|---|---|---|
| 0 (= `regret2-lns-1.0`) | 194 | — | — | — | — |
| 0.5 | 194 | 2 | +1.3 % | −27.7 % | 0.21 |
| 1.0 | 195 | 1 | +2.4 % | −32.1 % | 0.33 |
| 1.25 | 195 | 0 | +2.2 % | −36.2 % | 0.27 |
| 1.5 | 195 | 0 | +3.4 % | −39.7 % | 0.38 |
| **1.5 (final, with safeguard)** | **195** | **0** | **+3.0 %** | **−39.3 %** | **0.34** |
| 2.0 | 195 | 0 | +5.1 % | −40.7 % | 0.55 |
| 3.0 | 195 | 1 | +6.5 % | −43.4 % | 0.67 |

**Why weight 1.5.**

- **Below 1.25**, scenario E keeps a 14-hour day (840 min) while the fourth day stays empty. At 1.25 the split happens, but only by a 6-minute margin, and the hold-out lost stops on some instances at 0.5 and 1.0 (before the safeguard).
- **At 1.5**, the plans split where splitting is clearly worthwhile: A, C and H in `BASE_CAMP`, and E. They keep clusters together where geography matters: B's two clusters, D at Balanced (one minute over the target), and G.
- **At 2.0**, travel rises by another 1.7 points for 1 more point of overload removed. **At 3.0**, G is split: 346 more travel minutes to remove 134 over-target minutes, which is the kind of trade the term must avoid.
- **On the hold-out set**, 1.5 removes about 39 % of over-target minutes for about 3 % more estimated travel, which is 0.34 travel minutes per over-target minute removed.

**Why targets 360/480/600.**

- Moving every target **60 min lower** (300/420/540) gives inconsistent results, measured at weight 1.5:
  - It over-splits. D at Balanced loses its single 481-minute day to ACB/D (+49 travel), and H's two days become three (+46 travel).
  - Yet E still keeps its 840-minute day.
  - On the hold-out set, travel rises 5.2 % and the exact-match count is 194.
- Moving every target **60 min higher** (420/540/660) is laxer. C keeps its 410-minute *Relaxed* day, and A in `BASE_CAMP` keeps a 421-minute day. On the hold-out set, the exact-match count falls to 193.

**Provisional values.** The targets and the weight are provisional planning assumptions (DEVELOPMENT_PLAN A-17). They are not measured visitor behaviour. They were calibrated on synthetic instances with estimated travel only, and they need validation in Phase 8 field trials.

**Versioning and compatibility.**

- The four new `PlannerConfig` fields are `workload_target_min_relaxed`, `workload_target_min_moderate`, `workload_target_min_packed` and `overload_weight_percent`. They are part of the `regret2-lns-1.1` fingerprint.
- The default `algorithm_version` was `regret2-lns-1.1+f69eb9a7` until `regret2-lns-1.2` replaced it as the default (§7.9); `regret2-lns-1.1` stays selectable.
- For the earlier algorithms, the canonical configuration JSON leaves these fields out. `regret2-lns-1.0+26392fce` and `regret2-ls-1.0+05f644a3` are therefore unchanged, their regression fixtures are unchanged, and their outputs are byte-identical (tested).
- Stored itineraries keep their stored `algorithm_version`. Edits use only the Scheduler, as before, and never re-run or relabel the optimiser. Only a new generation uses the current default algorithm (`regret2-lns-1.2` since §7.9).
- `PlanRequest.pace` is an optional, planner-internal field. The API request and response schemas are unchanged.

### 7.9 Revision `regret2-lns-1.2` (known weekly closures)

*Implemented 23 December 2026 (owner-approved).*

**Problem.** Some sources publish a weekly closing day without hours that can be `VERIFIED` — for example "Holidays: Monday, National Holidays" for Hill Palace Museum and Krishnapuram Palace Museum. Under `UNVERIFIED` a weekday without listed periods is unknown, not closed (§7.1). `regret2-lns-1.1` could therefore schedule such a destination on its closing day.

**Input.** `StopInput.known_closed_weekdays` is a frozenset of weekdays 1–7, empty by default. The service fills it from the destination's known weekly closures (TECHNICAL_DESIGN §B4.7a). Request validation rejects a weekday outside 1–7, a closure for an `ALWAYS_OPEN` stop and a closure on a weekday that has opening intervals.

**Behaviour.** Only `regret2-lns-1.2` uses the input (`PlannerConfig.uses_known_closures`); earlier algorithms ignore it.

- The Scheduler never starts a visit on a known closed weekday, whatever the hours status (`VERIFIED`, `UNVERIFIED` or `UNKNOWN`). During generation that day is infeasible for the stop; in an edit the stop gets `CLOSED_ON_DAY` (§4.4).
- Pre-check (§5.4): a stop whose every available trip day is a known closed day is unscheduled with `CLOSED_ON_ALL_TRIP_DAYS`. Otherwise the remaining rules use only the days on which it is not known to be closed. On a trip that mixes closed and other days, the stop can be placed only on the other days.
- A HIGH priority never overrides a closure. The priority safeguards, objective levels, workload term, moves, budgets, calibration values and other unscheduled reasons are those of `regret2-lns-1.1`.
- Weekdays without a known closure keep the meaning of the hours status. Missing hours stay unknown; no closure is inferred from them.

**Versioning and compatibility.**

- New generations use `regret2-lns-1.2`; the default `algorithm_version` is `regret2-lns-1.2+84bcc3d4`. The configuration values equal those of `regret2-lns-1.1`; only the algorithm ID, and so the fingerprint, differs.
- Without known closures, `regret2-lns-1.2` produces exactly the same plans as `regret2-lns-1.1` (tested on the regression fixtures and the quality corpus, §11.3, §11.4).
- `regret2-lns-1.1+f69eb9a7`, `regret2-lns-1.0+26392fce` and `regret2-ls-1.0+05f644a3` are pinned and unchanged, and their regression fixtures still reproduce exactly.
- Stored itineraries keep their stored `algorithm_version`. Retrieval, listing and edits never rewrite it.
- **Edits apply the current closure constraints.** Edits re-time with the current Scheduler (§7.5). A stop that an older itinerary placed on a now-known closed weekday gets `CLOSED_ON_DAY`, and the itinerary becomes `INFEASIBLE` on its next edit. Its stored `algorithm_version` still names the algorithm that generated it.
- The generation request schema is unchanged. The destination detail gains `known_closed_days_of_week` (TECHNICAL_DESIGN §C7.4).

**Limitations.** Only closures that repeat on the same weekday every week are modelled. Public holidays (including the national holidays the palace sources list), festival, seasonal, occasional, temporary and unannounced closures are not (L-04).

---

## 8. Complexity and performance

Counts are Scheduler evaluations for n = 20, D = 14.

| Stage | Evaluations | Derivation |
|---|---|---|
| Construction (worst case) | ≈ 4,300 | Σ over rounds of (unplaced stops × available positions) = Σ_{j=1..20} j(34 − j) |
| One local-search pass | ≈ 2,500 | relocate ≈ 680, or-opt ≈ 1,300, swap ≈ 200, 2-opt ≈ 100, replace ≤ 100, insert ≈ 100 |
| Total | ≤ `evaluation_budget` (50,000) | |

Cost per evaluation in CPython was estimated at tens of microseconds before Phase 5. **Measured in Phase 5 (development machine, CPython 3.13):** about 10 µs per evaluation with incremental day re-simulation (memoised day simulations). `regret2-ls-1.0` plans the adversarial n = 20, D = 14 instance in 0.12 s (`BASE_CAMP`, 13,095 evaluations) and 0.19 s (`TOURING`, 18,806). `regret2-lns-1.0` uses its whole budget there and takes 0.35 s and 0.38 s (50,000 evaluations each); its slowest instance in the §11.3 corpora took 0.35 s. The default budget of 50,000 therefore stays; NFR-008's 2-second planner target is met by both.

`regret2-lns-1.1` with a pace runs two or three budgeted searches (§7.8). On the adversarial instance it takes 0.94–1.08 s with 100,000 evaluations (two budgets, both exhausted). Its slowest instance in the paced corpora took 1.12 s, and in the hold-out set 1.04 s. The complete three-search path, with every search using the whole default budget (150,000 evaluations), was measured on generated 20-stop, 14-day paced instances where it occurs. Over five sequential runs it took 0.99–1.22 s in `BASE_CAMP` (seed 3067) and 0.92–1.04 s in `TOURING` (seed 3079). The measurements were taken on an Intel Core i5-1334U laptop with CPython 3.13, and the outputs were identical in every run. A test checks that all three searches run and that each of three runs meets 2 s. NFR-008 is met, but with a smaller margin than `regret2-lns-1.0`. All figures come from the development machine with synthetic instances. Benchmark details are in DEVELOPMENT_PLAN Phase 5.

Matrix: a 21 × 21 table for n = 20 — one OSRM request. OSRM is configured with `--max-table-size 21`. OSRM documents this as the maximum locations supported in a distance-table query, but its implementation checks that sources × destinations does not exceed 21² (441 cells); the option does not directly cap the total number of coordinates. The backend independently enforces at most 21 total locations, including the origin. A full table using 21 locations produces a 21 × 21 matrix (441 cells). The 21 diagonal cells are returned and ignored.

---

## 9. Edge cases

| Case | Handling |
|---|---|
| Trip starts today, part of day 1 has passed | Day 1 start moved to now (rounded up); < 60 min left → empty day with `DAY_ALREADY_ENDED`. |
| Every place opens at 09:00, day starts 07:00 | Traveller leaves the start point later; no wait counted (H-5). |
| Destination open only on weekdays not in the trip | `CLOSED_ON_ALL_TRIP_DAYS`. |
| Every trip day is a known weekly closure (`regret2-lns-1.2`, §7.9) | `CLOSED_ON_ALL_TRIP_DAYS`, whatever the hours status and priority. |
| Trip mixes a known closed weekday with other days (`regret2-lns-1.2`) | The stop can be placed only on the other days; if they have no room, `INSUFFICIENT_TIME` or `TOO_FAR_FOR_DAY` as usual. |
| Split hours (morning + evening) | Interval search picks the first interval that fits the whole visit. |
| Visit longer than every interval | `VISIT_LONGER_THAN_OPENING`. |
| Start location equals a destination's coordinates | Zero-length leg; valid. |
| Two destinations at the same coordinates | Zero-length leg between them; valid. |
| No route between two points | Leg excluded (H-7); stop may still fit via other predecessors. |
| `BASE_CAMP` stop too far for a round trip | `TOO_FAR_FOR_DAY`. |
| `TOURING` day with no stops in the middle of a trip | Next day starts at the last stop of the nearest earlier day with stops. |
| More HIGH stops than capacity | HIGH stops compete among themselves by regret; extras get `INSUFFICIENT_TIME`. |
| Nothing fits | Itinerary saved with every stop unscheduled. |
| Destination deactivated after itinerary creation | Kept in the itinerary with `DESTINATION_INACTIVE`; edits still re-time it. |
| All legs estimated (routing disabled or OSRM unavailable) | Plan produced; every leg flagged; `estimated_legs` = leg count. |
| Unverified hours at night inside a late window | Allowed only with `OUTSIDE_LISTED_HOURS`, which the objective minimises. |
| Evaluation budget reached during local search | Search stops at the same evaluation count on every machine; deterministic result returned; `budget_exhausted = true` logged. |
| Safety timeout reached (defect) | `PlannerAborted` → `503 PLANNER_TIMEOUT`; nothing saved; no fallback plan (§7.4). |
| Same request repeated later on the trip's first day | Not the same input (day-1 window moved by the "today" rule); a different plan is legitimate. |

---

## 10. Known limitations

| ID | Limitation |
|---|---|
| L-01 | Heuristic; no optimality guarantee (stated in `plan_note`). |
| L-02 | Static-speed OSRM durations (no traffic) with a fixed buffer. |
| L-03 | Overnight location not modelled; in `TOURING` the next day starts at the last stop. |
| L-04 | Public holidays, festivals, seasonal and weather closures are not data; shown only in `notes`. Since `regret2-lns-1.2`, known weekly closures (the same weekday every week, §7.9) are data; public holidays and occasional closures are still not modelled. |
| L-05 | Opening intervals crossing midnight are not supported. |
| L-06 | Last-entry times are not modelled; the whole visit must end before closing (conservative). |
| L-07 | Driving only. Ferries are used where the OpenStreetMap road network includes them; their durations come from tags or a nominal 5 km/h speed, not timetables, and passenger-only ferries may be mis-tagged. |
| L-08 | Visit durations are estimates. |
| L-09 | No fixed-time experiences (performances, timed cruises). |
| L-10 | Fitting more destinations always beats shorter or lighter days. Since `regret2-lns-1.1`, days over the pace's comfortable target are discouraged by a soft cost (§7.8), but they are not prevented. The targets and weight are provisional (A-17), and a day can still exceed its target when splitting would add more travel than the overload removed. Itineraries generated with `regret2-ls-1.0` or `regret2-lns-1.0` keep their original layout. |
| L-11 | One start location per trip. |
| L-12 | No meal break is reserved (future enhancement); users may shorten windows or edit. |
| L-13 | Until Phase 6 (OSRM) is delivered, every travel time is a straight-line estimate (§5.3), not a road travel duration; plans across water and ghat roads may be optimistic, and unreachable pairs are not detected. |

---

## 11. Testing strategy

### 11.1 Scheduler unit tests (hand-calculated)

Single stop; delayed departure instead of a first-stop wait; mid-day wait within and above `MAX_WAIT_MINUTES`; split hours; closed weekday; `BASE_CAMP` return leg; `TOURING` chaining including an empty middle day; trip starting today; unverified hours met and not met; unknown hours; estimated legs flagged; each VIOLATION code in edit mode.

### 11.2 Invariant tests

On a corpus of generated instances (fixed seeds; synthetic coordinates inside the Kerala bounding box; estimator travel times; random hours including split and closed days), assert for every result:

- every requested stop appears exactly once (scheduled or unscheduled);
- the final Scheduler pass reports no VIOLATION;
- every visit to a `VERIFIED` destination lies inside an opening interval;
- every day lies within its window;
- when `budget_exhausted` is false: for every unscheduled HIGH stop and scheduled NORMAL stop, replacing the NORMAL stop with the HIGH stop at any position is infeasible (the Replace move's local-optimum property);
- `evaluations_used` ≤ budget (≤ 3 × budget for `regret2-lns-1.1` with a pace; both bounds assume construction fits within the budget, §7.8);
- `regret2-lns-1.1` never schedules fewer HIGH stops than `regret2-lns-1.0` on the same instance, and with equal HIGH stops never fewer NORMAL stops. The total number of stops is not asserted (§7.8);
- `regret2-lns-1.2` never schedules a stop on one of its known closed weekdays (40 generated instances with random closures), and on instances without known closures its output equals that of `regret2-lns-1.1` (§7.9).

### 11.7 Determinism tests

| Test | Assertion |
|---|---|
| Repeat run | Same instance planned twice in one process → identical `PlanResult` (serialised JSON compared byte for byte). |
| Cross-process | Same instance planned in separate processes with different `PYTHONHASHSEED` values → identical output. |
| Slow machine | Scheduler wrapped with an injected delay (total time still below the safety limit) → output identical to the undelayed run, and `evaluations_used` equal. |
| Budget exhausted | Budget set to 500 on a large instance → identical output on repeated and delayed runs; `budget_exhausted = true`. |
| Safety abort | `is_cancelled()` forced true mid-search → `PlannerAborted` raised; no `PlanResult` produced; API returns `503 PLANNER_TIMEOUT` and the database has no new itinerary. |
| Fingerprint | Changing any `PlannerConfig` value changes the fingerprint; unchanged config gives the same fingerprint across processes. The workload fields (§7.8) change only the `regret2-lns-1.1` and `regret2-lns-1.2` fingerprints; `regret2-lns-1.0+26392fce` and `regret2-ls-1.0+05f644a3` are pinned, and so are `regret2-lns-1.1+f69eb9a7` and `regret2-lns-1.2+84bcc3d4` (§7.9). |
| Purity | Static check: the `planner` package imports no `random`, `time`, `datetime`, `os`, `threading` or I/O modules. |

### 11.3 Quality benchmark against brute force

For instances with n ≤ 6 and D ≤ 3, enumerate every assignment and order, schedule each, and take the lexicographic best. Report match rate and travel gap. Initial Phase 5 target: the heuristic matches the exact objective on ≥ 95 % of this corpus and never schedules fewer stops than baselines A or B on larger instances. These are empirical results on test instances, not a guarantee.

**Measured in Phase 5** (`tests/test_planner_quality.py`; 100 brute-force instances, n = 3–6, D = 1–3; 40 baseline instances, n = 10–20, D = 2–14, half of them all-`NORMAL`; synthetic data):

| Algorithm | Exact objective matched | HIGH/NORMAL counts matched | Travel gap where levels 1–3 match | Fewer stops than baseline A or B |
|---|---|---|---|---|
| `regret2-ls-1.0` | 74 / 100 — target missed | 90 / 100 | mean 2.8 %, max 36.9 % | 7 / 40 (all against B) — target missed |
| `regret2-lns-1.0` | 97 / 100 — target met | 98 / 100 | mean 0.1 %, max 4.8 % | 0 / 40 — target met |
| `regret2-lns-1.1` (paced instances, own objective) | 98 / 100 — target met | 98 / 100 | not comparable (level 4 includes overload) | 0 / 40 — target met |
| `regret2-lns-1.2` (same paced instances; no known closures) | 98 / 100 — target met | 98 / 100 | not comparable (level 4 includes overload) | 0 / 40 — target met |

On the separate hold-out set (§7.7) `regret2-lns-1.0` matched 194 of 200 (97 %) and had no baseline shortfall in 60. Its three remaining misses on the corpus (two with fewer stops, one with 5 % more travel) need more than three stops rebuilt together; they are known and left as measured. The owner accepted `regret2-lns-1.0` on these results for M5 / Phase 5 (2 December 2026); all figures come from synthetic test instances, not real destination data (Q-19).

`regret2-lns-1.1` is measured on the same corpus, with each instance carrying its pace. Its exact objective is computed by brute force under its own objective, including the overload term. It matched 98 of 100. Its remaining misses, seeds 2021 and 2040, are of the same kind as those of `regret2-lns-1.0`. It had no baseline shortfall in 40. On the hold-out set it matched 195 of 200, with no shortfall in 60. The `regret2-ls-1.0` and `regret2-lns-1.0` rows were re-measured on the paced instances and are unchanged, because both ignore the pace.

### 11.4 Regression fixtures

Fixed JSON instances with snapshotted outputs; any output change requires a deliberate fixture update and, if behaviour changed, a new `algorithm_version`.

Each algorithm has its own snapshot file in `backend/tests/planner_fixtures/`. All four use the same instances:

| File | Algorithm |
|---|---|
| `regression.json` | `regret2-ls-1.0` |
| `regression_regret2-lns-1.0.json` | `regret2-lns-1.0` |
| `regression_regret2-lns-1.1.json` | `regret2-lns-1.1`; the instances carry their pace |
| `regression_regret2-lns-1.2.json` | `regret2-lns-1.2`; the same paced instances, without known closures, so the output equals `regret2-lns-1.1` |

The `regret2-ls-1.0` and `regret2-lns-1.0` files were not regenerated for `regret2-lns-1.1`, and both still reproduce exactly. The `regret2-lns-1.1` file was not regenerated for `regret2-lns-1.2`; it is checked with the `regret2-lns-1.1` configuration (`LNS_1_1_CONFIG`). Known-closure behaviour is tested separately (`tests/test_planner_known_closures.py`). A test also checks that `regret2-lns-1.0` ignores a pace.

### 11.5 Performance test

n = 20, D = 14, both trip styles, adversarial instance (all stops feasible on all days): planner wall time and `evaluations_used` recorded; must meet NFR-008 on the development machine.

### 11.6 Integration tests

Through the API with a mocked OSRM client: generation, edit with violations, edit requesting only changed legs (AC-030), version conflict, OSRM unavailable → estimates, invalid OSRM response → estimates, snap beyond threshold → estimated legs for that point only, planner safety abort → `503 PLANNER_TIMEOUT` with nothing saved (AC-032).

While Phase 7 is built without OSRM (DEVELOPMENT_PLAN Phase 7), these tests mock the routing service behind `RoutingService.matrix()` instead of an OSRM client: routing unavailable → every leg `ESTIMATED` (AC-029), and an edit requests only the changed legs (AC-030). The cases that need the OSRM client itself — invalid OSRM response and snap beyond threshold — are added when Phase 6 delivers it.
