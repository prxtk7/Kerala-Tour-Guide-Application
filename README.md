# Kerala Explorer

**Your Personal Kerala Travel Companion**

Kerala Explorer is a native Android application with a Python backend. It helps travellers discover tourist destinations in Kerala, see them on a map, select the places they want to visit, and turn that selection into a practical multi-day itinerary. The itinerary respects travel time, visit duration, daily availability and, where verified, opening hours.

The project is a modernised rebuild of *Kerala Tour Guide Application*, a B.Tech final-year project developed between September 2022 and May 2023. The original source code is not available. This is a fresh implementation informed by recollections of the original, not a port of it.

> **Status: functional prototype; development of the prototype is complete.** It is not production-ready.
>
> **Working and tested:**
> - backend authentication and the destination catalogue API;
> - the Android app's login, registration, destination browsing, map, preferences and trip selection;
> - the itinerary planning engine;
> - the backend itinerary API: generating, listing, viewing, renaming, editing and deleting saved itineraries;
> - the Android itinerary screens: creating, viewing, editing, renaming and deleting itineraries (tested on the emulator).
>
> **Not yet done:** the deferred validation — physical-device testing and an Accessibility Scanner assessment.
>
> **Not built yet:**
> - profile editing, password change and account deletion.
>
> **Catalogue:** a 33-destination prototype catalogue is imported into the development database (22 December 2026). Every record is conditionally acceptable and none is verified. Automated app tests use synthetic data; an end-to-end check of the main flows against this catalogue was run on the Android emulator on 23 December 2026.
>
> **Estimated travel times:** travel times are straight-line estimates, not road travel durations. Road routing is deferred.

---

## The problem

A traveller usually starts with a list of places they would like to see. Turning that list into a plan they can actually follow is tedious. They have to decide:

- which places fit on which day;
- in what order to visit them;
- how long the driving takes;
- how long each visit needs;
- whether each place is open at the time they would arrive.

The original student project addressed this with:

- a curated destination catalogue;
- a map;
- distance calculation;
- multi-day itinerary generation.

This rebuild keeps that purpose and puts reliable, explainable planning ahead of breadth of features. Where the app does not know something, such as unverified opening hours or an estimated travel time, it says so instead of hiding it.

## Approach

- **Backend-first contract.** A FastAPI service owns accounts, the catalogue, planning and (later) routing. The Android app is built against working, documented endpoints.
- **Deterministic heuristic planning.** The same inputs, travel times and configuration always produce the same itinerary. The planner is a heuristic and Kerala Explorer never calls an itinerary "optimal".
- **Honest data.** Every destination value carries a source. Unknown values stay unknown, unverified opening hours are labelled as such, and estimated travel times are labelled as estimates.
- **Licensing by design.**
  - No Google Maps content is used anywhere.
  - Maps use OpenStreetMap data, with a visible credit.
  - Destination descriptions are written independently.

## Prototype scope

Kerala Explorer is being completed first as a **prototype**: a working demonstration of the full planning flow on a small real-world catalogue. The prototype milestone is separate from the MVP. The MVP keeps its original requirements, including road travel durations from a routing engine. See the [development plan](docs/DEVELOPMENT_PLAN.md) for both definitions.

| Aspect | In the prototype |
|---|---|
| Destination catalogue | A small, curated **prototype dataset**: 33 destinations in 13 of the 14 districts, covering 11 of the 13 categories. It exists to demonstrate the application. It is not an authoritative tourism guide, a comprehensive directory or a commercial tourism service. Other districts stay empty. |
| Destination positions | Map positions are **representative points**: the visitor entrance where it is reliably known, otherwise a point at or within the attraction. Where a position may not be the entrance, the destination's notes say so. |
| Opening hours and fees | Taken from publicly available official information. Most will show as "not verified", and some as unknown. Only verified hours are enforced by the planner; unverified hours produce warnings. |
| Travel times | **Estimates.** The planner uses a straight-line estimate (great-circle distance × 1.4, at an average 35 km/h). Every leg is marked "Est.", and the app shows a banner. These are not road travel durations. Water crossings and ghat roads can make them optimistic. |
| Distance from a chosen origin | Implemented on the itinerary form: the straight-line distance from a map-picked point or a selected destination to each selected destination, labelled "Approx. direct distance". It is not a road or travel distance and shows no driving time. |
| Accounts | Registration, login, logout and authenticated account access. Profile editing and account deletion are specified for the MVP but are not part of the prototype milestone. |
| Road routing | Deferred. A self-hosted OSRM routing engine on OpenStreetMap data, called only by the backend, is designed but not implemented. It is required for the MVP, not for the prototype. |

Accommodation and hotel booking are out of scope. Meal breaks, driving caps, road-route polylines, regeneration and password reset by email are future enhancements ([PRODUCT_REQUIREMENTS §4.10](docs/PRODUCT_REQUIREMENTS.md#410-future-enhancements-not-in-mvp)).

## Functionality

| Area | Implemented | Not yet |
|---|---|---|
| Accounts (backend) | Registration, login, rotating refresh tokens with reuse detection, logout, current user, database-backed rate limiting | Profile update, password change, account deletion |
| Accounts (Android) | Registration and login screens, encrypted token storage, single-flight token refresh, logout | Profile editing, password change, account deletion |
| Travel preferences | Questionnaire and settings: preferred categories, pace and usual daily hours, with backend endpoints | — |
| Destination catalogue | Read-only API with paging, folded text search, district and category filters; CSV importer with dry run, reports and duplicate and proximity warnings | Verified destination records (all 33 are conditionally acceptable) |
| Discovery (Android) | Guest browsing; list with search and filters; "For you" filter from preferences; details with explicit "unknown" and "not verified" states | — |
| Map (Android) | MapLibre Native with OpenFreeMap tiles, clustered markers, numbered pins for the trip selection (in selection order), summary cards, visible OpenStreetMap credit | Current location |
| Selection (Android) | Up to 20 destinations on the device, cleared whenever anyone logs in or out | — |
| Itinerary planning engine | 1–14 days, 1–20 destinations with priorities, daily windows, `BASE_CAMP` and `TOURING` trips, verified-hours enforcement, unscheduled stops with reasons | — |
| Itinerary API (backend) | Generate and save an itinerary (pace and daily hours default to the user's preferences; a trip starting today never plans before the current time); list, view, rename and delete own itineraries; edit day assignment, order, daily hours and visit durations, re-timed without reordering, with problems reported and optimistic locking; per-user rate limits | Road travel durations (every leg is an estimate) |
| Itinerary screens (Android) | Create an itinerary from the selection (form pre-filled from preferences; start point on the map or at a selected destination; approximate direct distance from the start point to each destination); day view with estimated travel, waits, visit lengths, opening-hours status, warnings, feasibility and unscheduled destinations with reasons; day map; saved list; schedule editing with version-conflict handling; rename and delete | Current location as the start point |
| Distance from origin | Approximate direct (straight-line) distance from the chosen start point to each destination, on the itinerary form | Road distance and driving time |

**How it has been checked** (latest verified results, 23–24 December 2026):

- **Automated backend tests:** 1,661 passed and 2 expected failures (`xfail`: the legacy `regret2-ls-1.0` quality targets, recorded as missed). The run includes the planner regression fixtures for every algorithm version.
- **Android JVM unit tests:** 238 of 238 passed in the latest run (24 December 2026). `TokenAuthenticatorTest` is intermittent and not fixed: on 23 December 2026 it failed once in a full run (`expected:<20> but was:<30>`) and in one of five isolated reruns of the class.
- **Android instrumented tests** (API 37 emulator): 130 of 130 passed at the default display size (24 December 2026, after the destination-map pins were added). Before the final homepage test correction, the suite also passed at 360 dp and 320 dp widths, in landscape (101 tests) and at 200 % font scale, including 320 dp at 200 %; those configurations were not rerun after that correction.
- **Repeated reliability runs** of the two instrumented tests whose timing was corrected: the homepage test class passed 16 of 16 in each of three runs, its profile-loading test 20 of 20 in isolated runs, and that test's theme-screenshot variant 10 of 10; the catalogue loading test passed 30 of 30 in isolated runs.
- **Manual verification on the emulator:** one end-to-end pass of the main flows against the prototype catalogue (23 December 2026); a hands-on TalkBack pass of the itinerary screens and Accessibility Test Framework checks.

**Not yet done:**

- testing on a physical device;
- an Accessibility Scanner assessment.

Both remain outstanding. The prototype milestone accepts end-to-end validation on the emulator.

## Architecture

```mermaid
flowchart LR
    app["Android app<br/>(Java, MapLibre Native)"] -->|"JSON over HTTP(S), /api/v1"| api["FastAPI backend"]
    app -->|"map tiles"| tiles["OpenFreeMap<br/>(OpenStreetMap data)"]
    api --> db[("SQLite (development)<br/>PostgreSQL (planned)")]
    api --> planner["Planner<br/>(pure Python)"]
    api --> routing["Routing service<br/>estimator now"]
    routing -.->|"deferred"| osrm["Self-hosted OSRM<br/>(private, backend only)"]
    csv["Curated CSV files<br/>data/"] -->|"import command"| db
```

| Layer | Technology |
|---|---|
| Android client | Java, XML layouts, AndroidX, Material Components, MapLibre Native with OpenFreeMap tiles (no API key), Retrofit/OkHttp; `minSdk` 26, `targetSdk` 37 |
| Backend | Python 3.13, FastAPI, Pydantic, SQLAlchemy 2.x, Alembic |
| Database | SQLite for development; PostgreSQL planned for deployment |
| Authentication | Argon2id password hashing, 30-minute JWT access tokens, rotating refresh tokens; Android Keystore-backed token storage |
| Routing | Straight-line estimator today; self-hosted OSRM (Table service) designed and deferred |
| Destination data | Curated CSV files and an idempotent import command |

The legacy Google Distance Matrix API used by the original project is not used. Google designated it Legacy on 1 March 2025.

## Methods

- **Itinerary planning** (`backend/app/planner/`, algorithm `regret2-lns-1.2`) works in three stages:
  1. regret-2 insertion builds an initial plan;
  2. local search improves it;
  3. deterministic destroy-and-repair rebuilds small groups of stops.

  A fixed evaluation budget and fixed enumeration orders keep results identical across machines. Its objective is lexicographic. In order, it prefers more scheduled high-priority stops, more scheduled normal stops, fewer visits outside listed hours, less travel and less waiting.

  Since `regret2-lns-1.1`, the travel level also includes a soft cost for days longer than the trip pace's comfortable target. In practice:
  - It spreads stops across the available days when splitting does not add much more driving.
  - It never fills days for their own sake.
  - A safeguard keeps it from scheduling fewer high-priority stops than `regret2-lns-1.0`, and, at equal high-priority counts, fewer normal-priority stops. More high-priority stops can still mean fewer stops in total.

  The targets are provisional assumptions ([ITINERARY_ENGINE.md](docs/ITINERARY_ENGINE.md) §7.8).

  Since `regret2-lns-1.2`, a destination is never scheduled on a known weekly closing day published by a cited source, whatever the status of its opening hours ([ITINERARY_ENGINE.md](docs/ITINERARY_ENGINE.md) §7.9). Without known closures it plans exactly as `regret2-lns-1.1`. Saved itineraries keep the algorithm version they were generated with.

  On synthetic benchmarks `regret2-lns-1.0` matched the brute-force optimum on 97 of 100 small instances (`regret2-lns-1.1`: 98, under its own objective), and never scheduled fewer stops than the nearest-neighbour and greedy day-filling baselines on 40 larger ones ([ITINERARY_ENGINE.md](docs/ITINERARY_ENGINE.md)).
- **Scheduling** simulates each day in whole minutes. It covers departure, travel with a buffer and a pace-dependent transition time, waiting for opening, the visit, and the return in `BASE_CAMP` trips. It reports violations and data-quality flags instead of silently dropping problems.
- **Travel-time estimation:**
  - drive minutes = ⌈great-circle km × 1.4 ÷ 35 km/h × 60⌉;
  - every value is flagged `ESTIMATED`.
- **Itinerary service** (`backend/app/services/itineraries.py`) validates a request, fills missing values from the user's preferences, asks the routing service for one travel-time matrix and passes everything to the planner unchanged. It saves the days and stops with every leg's source. An edit keeps the submitted order and re-times it with the planner's scheduler. Legs whose endpoints did not change are reused, and only the changed legs are requested. Each saved itinerary has a version number, and an edit made from an out-of-date copy is refused.
- **Catalogue import** validates the CSV files (three, plus an optional file of known weekly closures whose evidence IDs are checked against the curation evidence log) in a dry run before writing anything. It warns about possible duplicates and destinations closer than 200 m, and each warning is reviewed and recorded before an import is accepted ([data/CURATION_GUIDE.md](data/CURATION_GUIDE.md)).
- **Data curation** uses official public sources for facts and Wikidata (CC0) for coordinates, with each coordinate's provenance and limitations recorded. OpenStreetMap is used for comparison only, and nothing comes from Google Maps. Descriptions are original.

## Limitations

- Travel times are straight-line estimates, not road travel durations, and can be optimistic across backwaters, islands and ghat roads. Every itinerary therefore carries at least an "estimated travel time" warning.
- An edit whose day would run past midnight is refused rather than saved.
- A planned visit is limited to 600 minutes. This affects only curated visits of 482 minutes or more at relaxed pace: the planned length is then shorter than the relaxed-pace length, and the stop shows an information note saying so. The capped value is a planning value rather than the curated duration; the app shows the planned length and, when it differs, the destination's listed estimate.
- The catalogue is a small prototype dataset (33 destinations, imported 22 December 2026); every record is conditionally acceptable and none is verified. Positions may be approximate, and most opening hours are unknown or unverified, so the planner warns about them rather than enforcing them. Known weekly closures are the exception: they are enforced. Two (Hill Palace Museum and Krishnapuram Palace Museum, Mondays) are in the curated data and were imported into the development database on 23 December 2026.
- Public holidays, festivals, seasonal and occasional closures and last-entry times are not modelled; they appear only in notes. Only weekly closures on a fixed weekday are modelled.
- The approximate direct distance on the itinerary form is a straight line between two points, not a road distance; road journeys are longer.
- The destination map numbers selected destinations in the order they were selected, not in planned visiting order (the day map shows that order). At wide zoom levels pins can overlap each other or a cluster, and a selected destination without usable coordinates gets no pin.
- Validation so far is on the Android emulator only: automated tests with synthetic data, plus one end-to-end pass with the prototype catalogue on 23 December 2026. The itinerary screens have had a hands-on TalkBack pass and Accessibility Test Framework checks on the emulator (light and dark themes, 200 % text); physical-device testing is still to come.
- No destination images. The login screen shows the backwater photograph, which the project owner owns and authorises for use and distribution; the homepage hero uses the photograph in local debug builds only and is black in release builds.
- No hosting or PostgreSQL deployment. Debug builds and an unsigned release build are built locally; there is no signed or published release.

## Running and exploring

### Backend (Windows, from `backend/`)

```
py -3.13 -m venv .venv
.venv\Scripts\python -m pip install -r requirements-dev.txt
.venv\Scripts\python -m pip install -e . --no-deps
copy .env.example .env      (then set JWT_SECRET_KEY and RATE_LIMIT_HMAC_KEY)
.venv\Scripts\alembic upgrade head
.venv\Scripts\python -m uvicorn app.main:create_app --factory --reload
```

The API is then available at `http://127.0.0.1:8000/api/v1`, with interactive OpenAPI documentation at `http://127.0.0.1:8000/docs`. Itineraries are under `/api/v1/itineraries` and need a logged-in user ([TECHNICAL_DESIGN §C9](docs/TECHNICAL_DESIGN.md#c9-itineraries)). Run the tests with `.venv\Scripts\python -m pytest`.

The catalogue is empty until destination files are imported:

```
.venv\Scripts\python -m app.cli.import_catalogue --data-dir ..\data --dry-run --report <path outside data\>
```

The [curation guide](data/CURATION_GUIDE.md) describes how files are prepared and reviewed before import.

### Android

Open `android/` in Android Studio and run the debug build on an emulator. From the command line, use:

- `gradlew.bat assembleDebug` to build;
- `gradlew.bat test` for unit tests;
- `gradlew.bat connectedDebugAndroidTest` for instrumented tests on a running emulator.

The debug build expects the local backend at `http://10.0.2.2:8000`. On Android 17 (API 37) the app asks for "Nearby devices" (local network) access, which must be allowed for it to reach the backend ([TECHNICAL_DESIGN §A4.1](docs/TECHNICAL_DESIGN.md#a41-android--backend-contract)).

Secrets are never committed. The JWT signing key and the rate-limit HMAC key come from environment variables or an untracked `backend/.env`.

## Documentation

| Document | Contents |
|---|---|
| [PRODUCT_REQUIREMENTS.md](docs/PRODUCT_REQUIREMENTS.md) | Vision, MVP boundary, functional and non-functional requirements, user journeys, acceptance criteria, visual identity |
| [TECHNICAL_DESIGN.md](docs/TECHNICAL_DESIGN.md) | System architecture, database design, REST API (`/api/v1`), architecture decision records |
| [ITINERARY_ENGINE.md](docs/ITINERARY_ENGINE.md) | Planning problem, constraints, algorithm, determinism, travel-time estimation, edge cases, testing |
| [DEVELOPMENT_PLAN.md](docs/DEVELOPMENT_PLAN.md) | Roadmap, Prototype Complete and MVP milestones, verified facts, assumptions, risks, privacy, open questions |
| [PROJECT_SCOPE_REASSESSMENT.md](docs/PROJECT_SCOPE_REASSESSMENT.md) | Reasoning behind the prototype scope, and the decisions taken on it |
| [data/CURATION_GUIDE.md](data/CURATION_GUIDE.md) | How destination data is researched, recorded, reviewed and imported |

## Repository layout

```
Kerala-Tour-Guide-Application/
├── README.md
├── .gitignore
├── docs/      project documentation, and the brand guide with its SVG mark masters
├── backend/   FastAPI service, planner, migrations and tests
├── android/   Android Studio project
└── data/      curated destination CSV files, curation guide and curation records
```

## Attribution

Maps use OpenStreetMap data via OpenFreeMap. The app shows a visible "© OpenStreetMap contributors" credit, linked to <https://www.openstreetmap.org/copyright>, wherever an OpenStreetMap-based map or OSM-derived value appears.
