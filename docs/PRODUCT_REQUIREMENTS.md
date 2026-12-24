# Product Requirements — Kerala Explorer

| Item | Value |
|---|---|
| Document status | Draft — Phase 0 final (consolidated); amended 5 December 2026 (owner decisions, DEVELOPMENT_PLAN and PROJECT_SCOPE_REASSESSMENT): FR-041 prototype form (approximate direct distance) and the phase mapping of FR-041 and FR-051 distinguishing estimated values (before Phase 6) from road routing (Phase 6). No requirement was removed or lowered in priority. |
| Product | Kerala Explorer — *Your Personal Kerala Travel Companion* |
| Platform | Native Android client + Python FastAPI backend |
| Related | [TECHNICAL_DESIGN.md](TECHNICAL_DESIGN.md), [ITINERARY_ENGINE.md](ITINERARY_ENGINE.md), [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md) |

---

## 1. Product vision

Kerala Explorer helps a traveller who does not know Kerala turn a list of places they want to see into a day-by-day plan they can actually follow. It combines a curated, source-referenced destination catalogue with realistic road travel times and a scheduler that respects daily availability and verified opening hours.

The product favours reliable planning over breadth of features. Where information is uncertain (unverified opening hours, estimated visit durations, estimated travel times) the app says so instead of hiding it.

### 1.1 Background

The original *Kerala Tour Guide Application* (Sept 2022 – May 2023) offered registration and login, a travel preference questionnaire, a manually curated destination catalogue, Google Maps integration, distance and travel-time calculation through the Google Distance Matrix API, multi-destination selection, and multi-day itinerary generation based on preferences and available hours. Its source code is unavailable, so these features are treated as product intent only; no implementation details are carried over.

### 1.2 Glossary

| Term | Meaning |
|---|---|
| **Destination** | A curated tourist place in Kerala stored in the catalogue. |
| **Selection** | The destinations a user has picked for a trip before generating an itinerary (held on the device). |
| **Itinerary** | A saved, multi-day plan owned by one user. |
| **Itinerary day** | One calendar date in an itinerary, with its own daily time window. |
| **Stop** | One requested destination within an itinerary: either *scheduled* (day, sequence, times) or *unscheduled* (with a reason). |
| **Daily time window** | The day's start time (earliest departure from the day's starting point) and end time (latest finish). |
| **Start location** | User-chosen starting point of the trip (map pin or current location) with a label. A coordinate only — no accommodation data. |
| **Trip style** | `BASE_CAMP`: every day starts and ends at the start location. `TOURING`: day 1 starts at the start location; each later day starts at the previous day's last stop. |
| **Leg** | Travel between two consecutive points in a day. |
| **Route optimisation** | Choosing the *order* of stops to reduce travel. |
| **Itinerary scheduling** | Assigning stops to *days and clock times* under time windows. |
| **Verified** | A value checked against a cited source on a recorded date (`last_verified_on`). |

---

## 2. Target users

| ID | User | Characteristics | Primary need |
|---|---|---|---|
| U-1 | International first-time visitor | Unfamiliar with Kerala's geography and road conditions; may pay different entry fees. | Understand what is realistically reachable in the days available. |
| U-2 | Domestic tourist from another state | Knows India, not Kerala; short trips (3–6 days). | Fit chosen places into limited days without overloading them. |
| U-3 | Kerala resident on a weekend trip | Knows broad geography, less sure of distances and hours. | Quick day plans across one or two districts. |
| U-4 | Data maintainer (project owner) | Curates destination data. | Update the catalogue safely and reproducibly from CSV files. |

---

## 3. User problems

| ID | Problem | Response |
|---|---|---|
| P-1 | Travellers do not know which destinations exist or where they are. | Catalogue with filters and an interactive map. |
| P-2 | Straight-line proximity is misleading; hill and congested roads are slow. | Road durations from a self-hosted OSRM routing engine on OpenStreetMap data, plus a planning buffer. |
| P-3 | Opening hours vary and information is scattered. | Hours per weekday with verification status; only verified hours are hard constraints. |
| P-4 | Splitting many destinations across days by hand is error-prone. | Automatic multi-day itinerary generation. |
| P-5 | Plans change during a trip. | Editable itineraries with server-side re-validation. |
| P-6 | Online travel information often presents guesses as facts. | Every destination carries a source and last-verified date; unknowns are shown as unknown. |

---

## 4. Functional requirements

### 4.0 MVP boundary

**MVP** = every requirement with priority **M** below. **S** (Should) items are built after all M items work end to end, if time allows. Items in §4.10 are **future enhancements** and are not designed in detail, not in the database, and not in the API contract.

Requirement IDs are stable: IDs moved to §4.10 are not reused.

### 4.1 Accounts and authentication

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| FR-001 | A visitor can register with email address, password and display name. Email addresses are unique (case-insensitive). | M | 1, 3 |
| FR-002 | A registered user can log in with email and password and receive an access token and a refresh token. | M | 1, 3 |
| FR-003 | The app renews an expired access token using the refresh token without asking the user to log in again, until the refresh token expires or is revoked. Concurrent requests trigger at most one refresh. | M | 1, 3 |
| FR-004 | A user can log out; logout revokes the refresh token on the server. | M | 1, 3 |
| FR-005 | A user can view and update their display name. | M | 1, 3 |
| FR-006 | A user can change their password by supplying the current password. All existing sessions are revoked. | S | 1, 9 |
| FR-007 | A user can permanently delete their account after re-entering their password; this deletes their profile, preferences, itineraries and refresh tokens. | M | 1, 9 |

### 4.2 Travel preferences

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| FR-010 | After first registration the app presents a short, skippable questionnaire capturing: preferred destination categories (zero or more), travel pace (`RELAXED`, `MODERATE`, `PACKED`), and usual daily start and end times. Defaults apply when skipped. | M | 2, 4 |
| FR-011 | A user can view and change their preferences at any time. | M | 2, 4 |
| FR-012 | Preferences pre-fill the itinerary request form (pace, daily times). Values remain editable per itinerary. | M | 8 |

### 4.3 Destination catalogue

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| FR-020 | A user can browse active destinations as a paginated list. | M | 2, 4 |
| FR-021 | A user can filter destinations by district and by category, individually or combined. | M | 2, 4 |
| FR-022 | A user can search destinations by free text matched against name, short description, location text and description, ignoring letter case and Latin diacritics ("kovalam" finds "Kōvalam"). | M | 2, 4 |
| FR-023 | A user can view destination details: name, description, district, location description, categories, coordinates, official website, estimated visit duration and its basis, weekly opening hours with verification status, domestic and foreign adult entry fees with status, image with attribution, notes, data source and last verification date. | M | 2, 4 |
| FR-024 | The destination list offers a "For you" filter that applies the user's preferred categories (rule-based; uses the standard list endpoint). | S | 4 |
| FR-025 | Unknown or unverified information is displayed explicitly ("Opening hours not verified", "Entry fee unknown"). The app never displays a guessed value as fact. | M | 2, 4 |
| FR-026 | Inactive destinations are hidden from browsing, search and the map, but remain visible inside existing itineraries with a "no longer listed" notice. | M | 2, 8 |

### 4.4 Map

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| FR-030 | A map screen shows a marker for every active destination, with marker clustering when zoomed out. | M | 4 |
| FR-031 | Tapping a marker shows a summary card; tapping the card opens destination details. | M | 4 |
| FR-032 | If the user grants location permission, the map shows their current location. All other features work without location permission. | S | 4 |
| FR-033 | For an itinerary day, the map shows numbered stop markers joined in visiting order by straight connector lines labelled as not being road routes. | S | 8 |

### 4.5 Selection, distance and travel time

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| FR-040 | A user can add destinations to and remove them from a trip selection from the list, details and map screens. The selection holds at most 20 destinations and survives app restarts. | M | 4 |
| FR-041 | For a chosen origin (current location, a map-picked point, or a selected destination), the user can view road distance and estimated driving time to each selected destination. **Prototype form, before Phase 6 (owner decision, 5 December 2026):** the app shows the straight-line (great-circle) distance from the origin to each selected destination, calculated from their coordinates and labelled "Approx. direct distance". It is never described as road distance or travel distance, shows no driving time and implies no routing accuracy. Current location is available as an origin only once FR-032 is implemented. Road distance and driving time arrive with Phase 6. | S | 8 (approx. direct distance); 6, 8 (road distance and driving time) |
| FR-042 | Every displayed travel duration indicates whether it came from the routing engine (self-hosted OSRM on OpenStreetMap data, source `OSRM`) or is a fallback estimate (`ESTIMATED`). New routing results are only ever `OSRM` or `ESTIMATED`. Itineraries stored before Phase 1.5 may carry the legacy source `ROUTES_API` (Google Routes API); it is preserved as historical provenance and never relabelled. How legacy values are displayed is decided in Phase 1.6 (DEVELOPMENT_PLAN Q-20). | M | 6, 8 |

### 4.6 Itinerary generation

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| FR-050 | A user can request an itinerary by providing: title; start date and end date (1–14 days inclusive); default daily start and end times; optional per-day time-window overrides; start location (map pin or current location, plus a label); trip style (`BASE_CAMP` or `TOURING`); pace; and 1–20 selected destinations, each with priority `HIGH` or `NORMAL`. | M | 7, 8 |
| FR-051 | The system generates a multi-day itinerary that respects daily time windows, road travel durations, estimated visit durations, and verified opening hours and closed days. When the trip starts today, no visit is scheduled before the current time. | M | 5, 7 (generation with estimated travel durations only); 6 (road travel durations — FR-051 is fully met only when Phase 6 is delivered) |
| FR-052 | Each scheduled stop shows day, sequence, arrival time, waiting time (if arriving before opening), visit start, departure time, travel time and distance from the previous point, and any data-quality issues. | M | 7, 8 |
| FR-053 | Destinations that cannot be fitted are returned as unscheduled with a machine-readable reason. They are never silently dropped. | M | 5, 7 |
| FR-054 | When not all destinations fit, generation prefers `HIGH` priority destinations over `NORMAL` ones. | M | 5 |
| FR-055 | The generated itinerary is saved automatically to the user's account. | M | 7 |
| FR-056 | The itinerary displays a statement that it is a heuristic plan and not guaranteed to be the best possible plan. The system never labels a plan "optimal". | M | 7, 8 |
| FR-057 | For identical inputs, identical travel-time data and identical planner configuration, generation produces an identical itinerary on any machine, or fails with an explicit error; it never returns a different itinerary because of machine speed or load. | M | 5 |

### 4.7 Itinerary management

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| FR-060 | A user can list their saved itineraries (title, dates, number of scheduled and unscheduled stops). | M | 7, 8 |
| FR-061 | A user can open a saved itinerary and see every day and stop. | M | 7, 8 |
| FR-062 | A user can rename an itinerary. | M | 7, 8 |
| FR-063 | A user can edit an itinerary's schedule: reorder stops within a day, move a stop to another day, move a stop to or from the unscheduled list, remove a stop, change a stop's visit duration, and change a day's time window. The server recalculates times for the submitted order and returns conflicts as issues; it never silently reorders the user's edits. Adding new destinations requires generating a new itinerary. | M | 7, 8 |
| FR-065 | A user can delete an itinerary. | M | 7, 8 |
| FR-066 | The most recently opened itineraries remain viewable without a network connection (read-only copy stored on the device). | S | 9 |
| FR-067 | Concurrent edits from two devices are detected; the later save is rejected with a conflict instead of overwriting. | S | 7 |

### 4.8 Destination data management

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| FR-070 | The maintainer can import destination data from CSV files using a single documented command. The import validates every row, is all-or-nothing, is idempotent, supports a dry-run mode that shows every update and every explicit clearing, and prints a summary (file checksums; inserted, updated, deactivated counts; cleared fields). The import is a patch, not a full snapshot: an empty cell never erases a stored value; an optional value is cleared only by the reserved token `__CLEAR__`; values the database holds but the files do not state are kept and listed by the dry-run. On a new destination an empty optional cell is stored as empty (`NULL`), never as blank text (TECHNICAL_DESIGN §B8). | M | 2 |
| FR-071 | Every destination record must cite a primary data source and, for new records, the date it was consulted. The last verification date is recorded or explicitly empty (never verified); citing a source does not make a record verified. Google Maps content and Google URLs are never accepted as provenance (TECHNICAL_DESIGN §B8.6). | M | 2 |
| FR-072 | Destinations absent from the CSV are reported and left unchanged; they are deactivated only when the maintainer runs the import with `--deactivate-missing` or sets `is_active = false`. Destinations are never deleted, so existing itineraries keep referential integrity. | M | 2 |

### 4.9 Visual identity

| ID | Requirement | Priority | Phase |
|---|---|---|---|
| FR-080 | The login and registration screens use the Kerala backwater visual identity defined in §9: full-screen backwater photograph, light blur, white authentication panel, Kerala Explorer branding, responsive framing on portrait and landscape screens. | M | 3 |
| FR-081 | The login background may use a slow ambient animation, disabled when the system "Remove animations" setting is on. | C | 3 |

### 4.10 Future enhancements (not in MVP)

| ID / item | Description | Reason deferred |
|---|---|---|
| FR-013 | Traveller origin (domestic/international) preference to order fee display. | Both fees are shown; low value. |
| FR-064 | Regenerate an existing itinerary. | Generating a new itinerary covers the need. |
| FR-073 | Persistent import-run audit table. | CLI summary plus Git history of the CSV is enough. |
| Road route polylines | Real road geometry per day via the OSRM `route` service. | Extra backend and Android map work; straight connectors suffice for MVP (FR-033). |
| Maximum daily travel time | Per-itinerary cap on driving minutes per day. | Day windows already bound each day; adds a constraint and data fields. |
| Meal break | Reserved lunch break in each day. | Adds non-trivial scheduling rules; users can widen windows or edit. |
| Travel-time cache | Persistent cache of OSRM results. | Whether stored OSM-derived travel values form an ODbL Derivative Database is unresolved (DEVELOPMENT_PLAN Q-03); low MVP volume. |
| Add destinations while editing | Insert new destinations into a saved itinerary. | Requires new routing data mid-edit; generate a new itinerary instead. |
| Password reset by email | "Forgot password" flow. | Requires an email-sending service and verified email addresses. |
| Traffic-aware planning, OR-Tools optimiser, translations, weather advisories | See DEVELOPMENT_PLAN "Later candidates". | Not required for a reliable first version. |

---

## 5. Non-functional requirements

| ID | Category | Requirement |
|---|---|---|
| NFR-001 | Security | Passwords are hashed with Argon2id. Plain-text passwords are never stored or logged. |
| NFR-002 | Security | All traffic outside local development uses HTTPS. Cleartext HTTP is permitted only in debug builds, only for the emulator host alias `10.0.2.2` and an explicitly configured development LAN address. |
| NFR-003 | Security | Secrets (JWT signing key, rate-limit HMAC key, database URL) come from environment variables. No secret is committed. The OSRM routing engine needs no key; it is reachable only from the backend (private network) and never from the Android app. |
| NFR-004 | Security | Users can read and modify only their own profile, preferences and itineraries. Requests for another user's itinerary return `404 Not Found`. |
| NFR-005 | Security | All request bodies, query parameters and path parameters are validated server-side with explicit types and bounds; unknown fields are rejected. |
| NFR-006 | Security / cost | Authentication endpoints and routing endpoints are rate-limited per client, using the real client IP (proxy headers trusted only from the hosting proxy). |
| NFR-007 | Performance | Destination list and detail requests: p95 server time ≤ 300 ms on the development machine with ≤ 1,000 destinations. |
| NFR-008 | Performance | Itinerary generation for 20 destinations over 14 days: planner computation target ≤ 2 s, end-to-end p95 target ≤ 6 s including one OSRM request. Targets are verified by benchmark in Phase 5 and Phase 7. |
| NFR-009 | Resource protection | One generation makes at most one OSRM Table request; one schedule edit requests only legs that changed. A routing request covers at most 21 locations (one origin + 20 destinations); the backend validates this before calling OSRM, independently of OSRM's table-size setting. Routing calls are per-user rate-limited and time-limited and are never retried. |
| NFR-010 | Resilience | If routing is disabled, OSRM is unavailable, or its response is invalid, the backend uses labelled distance-based estimates and still returns a result (itinerary or travel-time matrix). |
| NFR-011 | Accessibility | Text contrast ≥ 4.5:1, touch targets ≥ 48 dp, TalkBack content descriptions, text in `sp` usable at the largest system font scale, no information conveyed by colour alone. |
| NFR-012 | Accessibility | Non-essential animation is disabled when the system animator duration scale is 0. |
| NFR-013 | Privacy | Personal data is limited to email, display name, password hash, preferences and itineraries. A device location sent for a distance lookup is never stored. A start location the user saves in an itinerary is stored as part of that itinerary. Account deletion removes all personal data. |
| NFR-014 | Data integrity | No destination data is fabricated. Every record has a source; unknown values are stored as `NULL` / `UNKNOWN`. |
| NFR-015 | Maintainability | The itinerary planner is a pure Python package with no FastAPI, database or network imports, and ≥ 90 % line coverage. |
| NFR-016 | Maintainability | The backend test suite runs with one command and never calls external services or a live OSRM instance; optional live OSRM tests run only when explicitly enabled. |
| NFR-017 | Portability | The schema is managed by Alembic migrations and uses only types and constraints supported by both SQLite and PostgreSQL. |
| NFR-018 | Determinism | Planner output is a pure function of its inputs and configuration (FR-057; ITINERARY_ENGINE §7.4): integer arithmetic, sorted iteration, no randomness or clock reads, and a search limit counted in evaluations. A wall-clock safety abort exists only for defects and returns an error (`503 PLANNER_TIMEOUT`), never an alternative plan. |
| NFR-019 | Compatibility | Android `minSdk` 26; `targetSdk` as required by Google Play at release time (currently `compileSdk` and `targetSdk` 37, DEVELOPMENT_PLAN Q-12). Portrait phone layouts are primary; landscape must remain usable. |
| NFR-020 | Localisation readiness | All user-facing Android strings in string resources. Launch language English. All times are Kerala local time (IST, UTC+05:30). |
| NFR-021 | Observability | Structured backend logs with a request ID; never passwords, tokens, API keys or coordinates. |
| NFR-022 | Honesty | No user-facing text or API field claims an itinerary is optimal. |
| NFR-023 | Battery and data | Location requested only on demand; no background polling. |
| NFR-024 | Licensing | Wherever the app displays OSM-derived routing values (driving times, distances) or an OpenStreetMap-based map, it shows a visible "© OpenStreetMap contributors" credit linked to <https://www.openstreetmap.org/copyright>, readable without interacting with the map or screen. The routing API returns this attribution with every matrix response. |

---

## 6. User journeys

### J-1 First-time international traveller onboarding (U-1)

1. Opens the app and sees the backwater login screen.
2. Registers (FR-001).
3. Completes the questionnaire: prefers `BACKWATER`, `HERITAGE`, `HILL_STATION`; pace `RELAXED`; 08:30–18:30 (FR-010).
4. Lands on the destination list; taps "For you" to see matching destinations (FR-024).

### J-2 Discover destinations (U-1, U-2, U-3)

1. Opens the map; sees clustered markers (FR-030).
2. Taps a marker, reads the summary card, opens details (FR-031, FR-023).
3. Sees "Opening hours verified on <date>" or "Opening hours not verified" (FR-025).
4. Adds the destination to the selection (FR-040).

### J-3 Plan a four-day trip (U-2)

1. Opens the selection (9 destinations).
2. Chooses "Create itinerary": dates, `TOURING`, start location pinned at their arrival station, 08:00–19:00, first day 13:00–19:00 because of a late arrival; marks two destinations `HIGH` (FR-050).
3. Receives a four-day plan; one destination is unscheduled with reason `CLOSED_ON_ALL_TRIP_DAYS` (FR-051 – FR-053).
4. Views day 2 on the map with numbered markers (FR-033).

### J-4 Adjust an itinerary (U-2)

1. Moves a stop from day 3 to day 2 and shortens another stop's visit (FR-063).
2. Server re-times the affected days and returns a `CLOSES_BEFORE_VISIT_ENDS` violation.
3. User moves that stop to the next morning; the violation clears.

### J-5 Return during the trip (U-2)

1. Opens the app with poor connectivity.
2. Opens the saved itinerary from the device copy (FR-066).

### J-6 Update the catalogue (U-4)

1. Edits the CSV files, adding sources and verification dates.
2. Runs the import with `--dry-run`, fixes reported errors, runs it for real (FR-070).
3. Reads the printed summary: 3 inserted, 5 updated, 1 missing from the CSV (warning, unchanged). Re-runs with `--deactivate-missing` to retire it (FR-072).

---

## 7. Explicitly excluded features

| Excluded | Reason |
|---|---|
| Accommodation search, listings or booking | Out of scope by decision. |
| Payments, ticketing, entry-fee purchase | No payment domain. |
| Transport booking (train, bus, taxi, ferry, houseboat) | Third-party integration and liability. |
| Turn-by-turn navigation | Google Maps already does this. |
| Real-time traffic rescheduling | Plans are for future dates (ADR-012). |
| Public-transport timetables | No reliable machine-readable source; driving only. |
| Overnight activities | Overlaps accommodation; breaks the day model. |
| Reviews, ratings, user photos, social sharing | Moderation burden. |
| User-submitted destinations | Conflicts with curated data policy. |
| AI assistants or learned recommendations | Rules suffice (FR-024). |
| Offline maps, admin web panel, iOS/web clients, push notifications | Not needed for the product goal. |

---

## 8. Acceptance criteria

### Accounts

| ID | Covers | Criterion |
|---|---|---|
| AC-001 | FR-001 | Registering with a new email returns 201 and tokens; registering again with the same email in different letter case returns 409 `EMAIL_ALREADY_REGISTERED`. |
| AC-002 | FR-001, NFR-001 | The stored password hash begins with `$argon2id$` and never equals the submitted password. |
| AC-003 | FR-002 | Login with a wrong password and with an unknown email both return 401 `INVALID_CREDENTIALS` with identical bodies. |
| AC-004 | FR-003, FR-004 | After logout, the old refresh token returns 401. Presenting an already-rotated refresh token revokes every token in its family. |
| AC-005 | FR-003 | In an Android instrumented test, five concurrent requests made with an expired access token cause exactly one `/auth/refresh` call, and all five succeed. |
| AC-006 | FR-007 | After account deletion, the user's itineraries, preferences and tokens no longer exist and login fails. |

### Destinations and map

| ID | Covers | Criterion |
|---|---|---|
| AC-010 | FR-020, FR-021 | Filtering by `district=ERNAKULAM&category=HERITAGE` returns only active destinations satisfying both. |
| AC-011 | FR-022 | Searching "fort" returns destinations whose name, short description, location text or description contains "fort" in any letter case; searching "edakkal" finds "Édakkal"; "strasse" finds "Straße" (full Unicode case folding); composed and decomposed accents match alike; Malayalam names are matched unchanged; the results are identical on SQLite and PostgreSQL. |
| AC-012 | FR-025, NFR-014 | A destination with `opening_hours_status = UNKNOWN` shows "Opening hours unknown" and the API returns `"opening_hours": []`, `"closed_days_of_week": null` and `"opening_hours_warning": "HOURS_UNKNOWN"`. An `UNVERIFIED` destination with no periods on Monday is not reported as closed on Monday (`closed_days_of_week: null`, warning `HOURS_UNVERIFIED`). *Planner 1.2:* a weekly closure published by a cited source is returned separately in `known_closed_days_of_week` (for example `[1]`) and shown as "Closed on Mondays (published by source)"; `closed_days_of_week` stays `null` and the hours stay unverified (TECHNICAL_DESIGN §C7.4). |
| AC-013 | FR-026 | A destination deactivated by import (`is_active = false` or `--deactivate-missing`) disappears from list, search and markers but remains in existing itineraries and in `GET /destinations/{id}` with `is_active = false`. |
| AC-014 | FR-030, FR-031 | With a synthetic test dataset of 200 destinations, the map clusters when zoomed out and shows individual markers when zoomed in; tapping a marker opens its card. |
| AC-015 | FR-032 | With location permission denied, every feature except "use my location" works without errors. |
| AC-016 | NFR-024 | `POST /routes/matrix` returns `attribution` `{text: "© OpenStreetMap contributors", url: "https://www.openstreetmap.org/copyright"}`; every Android screen showing OSRM-derived values or an OSM-based map displays that credit visibly with the link (verified in Phases 4 and 8). |

### Itineraries

| ID | Covers | Criterion |
|---|---|---|
| AC-020 | FR-050 | Requests with end before start, > 14 days, > 20 destinations, duplicate IDs, or a day window < 2 hours return 422 with a specific code. |
| AC-021 | FR-051 | For every generated itinerary in the planner test corpus: every visit to a `VERIFIED` destination lies within one of its opening intervals for that weekday; each day lies within its window; no destination appears twice; the final Scheduler pass reports no violation. |
| AC-022 | FR-051 | Generating at 15:10 IST for a trip starting today schedules no day-1 visit before 15:10. |
| AC-023 | FR-053 | A destination verified as closed on every trip weekday is unscheduled with reason `CLOSED_ON_ALL_TRIP_DAYS`. From `regret2-lns-1.2`, so is a destination whose known weekly closures cover every trip weekday, whatever its hours status (ITINERARY_ENGINE §7.9). |
| AC-024 | FR-054 | Where only one of two otherwise identical destinations fits, the `HIGH` one is scheduled. |
| AC-025 | FR-057, NFR-018 | Two generations with the same input, the same mocked travel times and the same configuration produce identical schedule JSON and the same `algorithm_version` (excluding IDs and timestamps), including when the evaluation budget is exhausted. |
| AC-026 | FR-063 | A reordered schedule is returned in the submitted order with recalculated times and any violations; `feasibility_status` reflects the worst severity. |
| AC-027 | FR-067 | An edit with a stale `version` returns 409 `VERSION_CONFLICT` and changes nothing. |
| AC-028 | NFR-004 | User B requesting user A's itinerary receives 404. |
| AC-029 | NFR-010 | With the OSRM client mocked as unavailable or returning an invalid response, generation succeeds and every leg has `travel_duration_source = ESTIMATED`. |
| AC-030 | NFR-009 | With a mocked OSRM client, a schedule edit that moves one stop requests only the legs whose endpoints changed. |
| AC-031 | FR-056, NFR-022 | No API field or Android string describes an itinerary as "optimal". |
| AC-032 | FR-057, NFR-018 | When the planner safety abort is forced, generation returns `503 PLANNER_TIMEOUT`, saves nothing and returns no itinerary. |
| AC-033 | FR-057, NFR-018 | Planning the same instance with an artificially slowed Scheduler (below the safety limit), and in processes with different `PYTHONHASHSEED` values, yields output identical to the normal run. |

### Data import

| ID | Covers | Criterion |
|---|---|---|
| AC-040 | FR-070 | Running the import twice on unchanged files reports 0 inserted, 0 updated, 0 deactivated and 0 cleared fields on the second run. |
| AC-041 | FR-070 | A file with one invalid row is rejected entirely; the database is unchanged; the error names file, row and column. |
| AC-042 | FR-071 | A row with an empty `source_name` is rejected; a `source_url` or `image_source_url` on a Google host is rejected; an `image_ref` that is a URL rather than a relative path is rejected; a new destination without `source_retrieved_on` is rejected. |
| AC-043 | FR-070 | For an existing destination, an empty optional cell leaves the stored value unchanged, `__CLEAR__` sets it to empty, and the dry-run lists both the update and the clearing; `__CLEAR__` inside ordinary text is rejected; the dry-run lists stored values the files do not state; a new destination imported with empty optional cells stores `NULL`, never an empty string. |
| AC-044 | FR-072 | Importing a file that omits an existing destination leaves it active and unchanged and reports a warning; with `--deactivate-missing` it becomes inactive and is not deleted. |
| AC-045 | FR-070 | Changing an existing destination's hours status to `UNKNOWN` or `ALWAYS_OPEN` removes its stored opening-hours rows and the dry-run lists each removed row; hours rows supplied for a destination with such a status are rejected. |

### Visual identity and accessibility

| ID | Covers | Criterion |
|---|---|---|
| AC-050 | FR-080 | On a 1080 × 2400 portrait device the thatched houseboat canopy is visible below the authentication panel; on a landscape or tablet window the full scene is shown without distortion. |
| AC-051 | FR-081, NFR-012 | With "Remove animations" enabled, the login background is static. |
| AC-052 | NFR-011 | Accessibility Scanner reports no contrast or touch-target issues on the login, list, details and itinerary screens. |

---

## 9. Visual identity — login screen

*Design brief only; not implemented. Implementation phase: 3.*

| Item | Value |
|---|---|
| Requirements | FR-080, FR-081, NFR-011, NFR-012, AC-050 – AC-052 |
| Implementation phase | Phase 3 |

### 9.1 Purpose

The original application's login screen showed a Kerala backwater scene — a traditional houseboat, coconut palms along the waterway, warm golden light and reflections on calm water — very lightly blurred, with a prominent white authentication panel near the centre. Kerala Explorer keeps this identity: calm, warm and unmistakably Kerala.

---

### 9.2 Reference photograph

| Item | Value |
|---|---|
| Supplied by | Project owner |
| Stored at | `docs/assets/reference/login_background_reference.png` — **reference asset; keep unchanged**; kept local, not in the public repository |
| Format | PNG, 2048 × 1152 px (16:9 landscape), RGBA, ~3.6 MB |
| Content | Thatched houseboat entering from the right (bow tip ≈ 43 % of width; canopy ≈ 62 %–100 % of width; boat between ≈ 52 % and 75 % of height); coconut palms in morning haze; pale cream-gold sky in the upper third; dark rippled water with reflections in the lower third. |
| Location | Described by the owner as Alleppey (Alappuzha) backwaters; not independently verified. The app shows no caption naming a place. |
| Licence | **Owned by the project owner (confirmed 23 December 2026).** The owner holds the rights to the photograph and authorises its use in the app and its public distribution (DEVELOPMENT_PLAN Q-04, closed; R-13). *History:* until then its source, creator and licence were recorded as untraced and it was treated as not rights-cleared: kept out of Git, release builds and any build given to others. |
| Prototype use (22 December 2026) | At the owner's explicit request, the photograph is the homepage hero background **in local debug builds only**. Derivatives: a 9:16 portrait crop (x 1200–1848, full height) upscaled with Lanczos-3 to 1080 × 1920, and the full frame re-encoded at 2048 × 1152, both JPEG, in the git-ignored `android/app/src/debug/res/drawable-nodpi/home_hero_portrait.jpg` and `home_hero_landscape.jpg`. Release builds contain neither and show a black fallback (`main/res/drawable-nodpi/home_hero_*.xml`). This homepage use is unchanged by the ownership confirmation. |
| Login use (23 December 2026) | After the ownership confirmation, the login screen shows the photograph in debug and release builds: byte copies of the two derivatives above, tracked as `android/app/src/main/res/drawable-nodpi/login_background_portrait.jpg` and `login_background_landscape.jpg`, shown with `centerCrop` under a 60 % black scrim (`login_background_scrim.xml`), without blur. The registration screen keeps its plain background. |
| Git | The two login copies are tracked and may be published. By owner decision the original and the homepage debug derivatives stay excluded from Git by the root `.gitignore`. |

No replacement image has been generated or substituted. The derivatives above are crops, resampling and re-encoding of this file only; no detail was added. The original file is unchanged (SHA-256 `0a5a40a09666c748b1e85baa5305240e4a59ec40e39e0613978f55c369b2c896`). Q-04 is closed: the login screen uses the two existing derivatives ("Login use" above), not the WebP crops and blur proposed in §9.3–§9.5, which remain unimplemented proposals.

---

### 9.3 Responsive framing

#### 9.3.1 The portrait-cropping problem

The photograph is 16:9 landscape and only **1152 px tall**. On a 1080 × 2400 portrait phone (9:20):

- A plain `centerCrop` scales the image by height (× 2.08) and shows only about 25 % of its width — roughly the 37 %–63 % band. That band contains palms, water and the boat's bow, but **cuts off most of the thatched canopy**, the scene's most recognisable element.
- The boat sits at 52 %–75 % of the height, so a vertically centred panel would cover it.
- Any portrait crop is upscaled about 2.1–2.4 × on modern phones. The light blur in §9.4 hides this softness; a sharper result would need a higher-resolution original.

#### 9.3.2 Proposed login-screen solution: two resource-qualified crops (deferred — Q-04)

**Update (23 December 2026):** Q-04 is closed and the login screen shows the photograph using the existing derivatives (§9.2, "Login use"); this proposal stays unimplemented and is kept as history.

**Status until 23 December 2026: proposal only — not approved, not implemented, deferred until Q-04 is resolved.** The login and registration screens showed a plain-colour background and no photograph (§9.7). While R-13 is active the supplied photograph must not be placed in `main/res` or in any resource set that reaches a release build. These crops may be produced only from a rights-cleared image — the supplied photograph once its rights are established, or a cleared replacement, whose regions would then be re-derived.

This proposal is separate from the current **homepage hero** (§9.2, "Prototype use"): that implementation is confined to local debug builds, uses its own git-ignored derivatives (`home_hero_portrait.jpg`, `home_hero_landscape.jpg`) positioned by a focus-point image matrix, and falls back to black in release builds. It does not implement, approve or replace the login-screen treatment below.

Proposal: no custom image-matrix code; Android picks the asset by configuration.

| Proposed resource (not created) | Source region of the original | Size | Used on |
|---|---|---|---|
| `android/app/src/main/res/drawable-nodpi/alleppey_backwaters.webp` | Portrait 9:16 crop, **top-anchored**: y 0–1024, x ≈ 1042–1618 (centred near 65 % of the width) | 576 × 1024 | Portrait phones and portrait tablets |
| `android/app/src/main/res/drawable-land-nodpi/alleppey_backwaters.webp` | Full frame | 2048 × 1152 | Landscape phones, landscape tablets, wide windows |

Why these regions:

- Centring near 65 % of the width keeps the hull and the front of the canopy in frame even after `centerCrop` trims the sides on 9:20 screens.
- Anchoring to the top (dropping ~11 % of plain water at the bottom) moves the boat to ≈ 59 %–84 % of the asset height, i.e. **below** the panel.
- `drawable-nodpi` prevents density scaling of large bitmaps (a bitmap in plain `drawable/` is treated as mdpi and scaled up on dense screens, wasting memory). Decoded sizes: ≈ 2.4 MB (portrait) and ≈ 9.4 MB (landscape).
- WebP at quality ~80 targets < 300 KB per file; the 3.6 MB PNG is not shipped.

The suggested path in the brief (`app/src/main/res/drawable/alleppey_backwaters.jpg`) is kept in spirit — same resource name — with the `-nodpi` / `-land-nodpi` qualifiers and WebP format as improvements.

The `ImageView` uses `scaleType="centerCrop"`. Exact crop coordinates are starting values; they are confirmed on a 1080 × 2400 phone, a 9:16 phone, a portrait tablet and a landscape window (AC-050).

#### 9.3.3 Layout

```
Portrait                                  Landscape / tablet
┌────────────────────────────┐            ┌──────────────────────────────────────────┐
│  (sky / palms)             │            │ (palms)        ┌──────────────┐          │
│      KERALA EXPLORER       │            │                │ KERALA       │          │
│  Your Personal Kerala      │            │                │ EXPLORER     │ (sky)    │
│  Travel Companion          │            │                │ Email        │          │
│  ┌──────────────────────┐  │            │                │ Password     │          │
│  │ Email                │  │            │                │ [ Log in ]   │          │
│  │ Password             │  │            │                │ Create acct  │          │
│  │ [     Log in     ]   │  │            │                └──────────────┘          │
│  │ Create account       │  │            │ (water)                (houseboat)       │
│  └──────────────────────┘  │            └──────────────────────────────────────────┘
│      (houseboat canopy,    │
│       water, reflection)   │
└────────────────────────────┘
```

| Element | Portrait | Landscape / ≥ 600 dp wide |
|---|---|---|
| Panel width | ~88 % of screen, max 420 dp | 360–420 dp |
| Panel position | Horizontally centred; vertical bias ≈ 0.35; compact height so its bottom edge sits above ≈ 58 % of the screen | Vertically centred, horizontally centred or slightly left so the houseboat on the right stays visible |
| Brand | Above the panel on the sky, or at the top of the panel | Inside the panel |
| Scrolling | Content in a `ScrollView`/`NestedScrollView` with insets handling, so fields stay visible above the keyboard and at large font sizes | Same |

Panel content: email, password (show/hide), primary "Log in", secondary "Create account". "Forgot password" is omitted until a reset flow exists.

Typography: one sans-serif family (Material default or one embedded font), two weights; brand in medium weight with generous letter spacing.

---

### 9.4 Depth, blur and overlay

| Treatment | Recommendation |
|---|---|
| Blur | Very light Gaussian blur baked into each processed asset — identical on every Android version, no runtime cost, and it masks upscaling softness. (`RenderEffect` blur exists only from API 31.) |
| Overlay | None behind the panel: dark text on opaque white already has high contrast. A subtle top gradient scrim only if brand text sits directly on the sky and fails contrast. |
| Brand colour | The sky is pale cream-gold, so white text over it would likely fail 4.5:1. Use a dark brand colour, place the brand in the panel, or add the scrim; verify with a contrast checker. |
| Panel | Opaque white, corner radius 16–20 dp, soft elevation. |
| Palette | Sample warm gold, palm green and deep water tones from the processed assets; check every text/background pair for ≥ 4.5:1. |

---

### 9.5 Motion

| Item | Rule |
|---|---|
| Ambient drift (optional, FR-081) | Scale 1.00 → 1.06 and horizontal translation within ±3 % of the view width over 20–30 s, reversing smoothly. Translation never exceeds half the extra width from scaling, so no image edge is revealed. |
| Parallax | Not used: sensor parallax costs battery, can cause discomfort and adds little. |
| Reduced motion | If `ValueAnimator.areAnimatorsEnabled()` is false ("Remove animations"), show the static image (AC-051). |
| Lifecycle | Start in `onStart`, stop in `onStop`. |
| Performance | Animate only `scaleX`, `scaleY`, `translationX`; no per-frame bitmap work. |

---

### 9.6 Accessibility

- Background image is decorative: `importantForAccessibility="no"`.
- Visible labels on every field; errors announced by TalkBack and shown with text and icon, not colour alone.
- Touch targets ≥ 48 dp; text in `sp`; usable at the largest font scale (content scrolls).
- Focus order: brand → email → password → show/hide → log in → create account.

---

### 9.7 Phase 3 checklist

1. Resolve the photograph licence (Q-04). Until then, use a neutral placeholder colour. — **Done (23 December 2026):** the project owner owns the photograph; the login screen shows it (§9.2, "Login use").
2. Produce the two crops from the original (§9.3.2), apply light blur, export WebP.
3. Sample palette; verify contrast.
4. Implement layouts for portrait and landscape, keyboard and font-scale handling, optional motion with the reduced-motion check.
5. Run AC-050 – AC-052 on the device set in §9.3.2 and with TalkBack.

**M2 (Phase 3) status:** M2 builds the login and registration layouts (step 4) on the neutral placeholder colour from step 1. The photograph crops, blur and palette (steps 2–3), the optional ambient motion and AC-050/AC-051 wait for Q-04. M2 verifies TalkBack login on the emulator; physical-device checks are deferred (DEVELOPMENT_PLAN Phase 3).
