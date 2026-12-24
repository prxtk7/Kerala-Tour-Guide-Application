# Technical Design — Kerala Explorer

| Item | Value |
|---|---|
| Document status | Draft — Phase 0 final (consolidated) |
| Contents | [Part A — System architecture](#part-a--system-architecture) · [Part B — Database design](#part-b--database-design) · [Part C — API specification](#part-c--api-specification) · [Part D — Architecture decision records](#part-d--architecture-decision-records) |
| Related | [PRODUCT_REQUIREMENTS.md](PRODUCT_REQUIREMENTS.md), [ITINERARY_ENGINE.md](ITINERARY_ENGINE.md), [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md) |

Section numbers carry their part letter (e.g. §A4.1, §B4.5, §C2.4). ADR IDs are unchanged.

---

## Part A — System architecture

### A1. Assessment of the proposed architecture

Proposed baseline: Android app → HTTPS/JSON → FastAPI backend with Authentication, User Profile, Destination, Travel Preferences, Routing and Itinerary Generation services → SQLAlchemy → SQLite; backend → self-hosted OSRM on OpenStreetMap data (*amended in Phase 1.5*, ADR-017; originally the Google Routes API); app → an OpenStreetMap-based map (MapLibre Native, planned; originally the Google Maps SDK).

**Verdict: appropriate, with these modifications.**

| # | Modification | Reason |
|---|---|---|
| M-1 | The six "services" are **modules in one FastAPI application** (modular monolith). | One developer, one database, low traffic; separate deployables add networking and deployment work with no benefit (ADR-008). |
| M-2 | *User Profile* and *Travel Preferences* form one **users module**; preferences are columns on `users`. | 1:1 data with the same owner and lifecycle. |
| M-3 | *Itinerary Generation* splits into an **itinerary service** (validation, persistence, authorisation) and a pure **planner package**. | The planner is the main technical risk; it must be testable without FastAPI, a database or a network. |
| M-4 | *Routing* is a **routing service** combining an OSRM Table-service client and a fallback estimator (*amended in Phase 1.5*; the daily element budget is removed). | Bounded resource use and resilience (NFR-009, NFR-010). No routing persistence or cache in Phase 1.5; a persistent cache is deferred (Q-03). |
| M-5 | **Alembic** migrations. | Controlled SQLite → PostgreSQL path (ADR-004). |
| M-6 | **CSV import command** (CLI, not HTTP). | No admin API (ADR-007). |
| M-7 | **Pydantic schemas** separate from **SQLAlchemy models**. | API contract independent of storage; no accidental field leakage. |
| M-8 | **No routing key** (*amended in Phase 1.5*). OSRM is reachable only from the backend; the Android app never calls it. Any map-tile key is decided with the tile provider (DEVELOPMENT_PLAN Q-07). | ADR-017 (supersedes the routing part of ADR-006). |
| M-9 | Versioned base path **`/api/v1`**. | Installed apps update slowly. |
| M-10 | **No separate repository layer.** Services use the SQLAlchemy session directly; reusable queries live as functions in each module. | A repository layer over an ORM adds a pass-through file per entity without benefit at this size. |

Deliberately not used: microservices, message queues, Redis, background workers, GraphQL, Docker for running the backend in local development (Docker is used only for the OSRM routing engine, §A8), a separate auth server. Generation runs synchronously within the request.

---

### A2. System context

```mermaid
flowchart LR
    traveller["Traveller<br/>(Android phone)"]
    maintainer["Data maintainer"]
    app["Kerala Explorer<br/>Android app"]
    api["Kerala Explorer<br/>FastAPI backend"]
    db[("SQLite (dev)<br/>PostgreSQL (prod)")]
    csv["Curated CSV files<br/>data/*.csv"]
    tiles["Map tile provider<br/>(MapLibre Native; chosen in the Android map phase)"]
    osrm["OSRM routing engine<br/>(self-hosted, private)"]
    osm["OpenStreetMap extract<br/>(Geofabrik, prepared manually)"]

    traveller --> app
    app -- "HTTPS JSON /api/v1" --> api
    app -. "map tiles (future)" .-> tiles
    api -- "SQLAlchemy" --> db
    api -- "HTTP POST /table (private network)" --> osrm
    osm -- "prepare.ps1" --> osrm
    maintainer --> csv
    csv -- "import command" --> api
```

---

### A3. Backend architecture

#### A3.1 Module structure

```mermaid
flowchart TB
    subgraph http["HTTP layer (FastAPI routers)"]
        r_auth["auth"]
        r_users["users"]
        r_dest["destinations + reference data"]
        r_routes["routes"]
        r_itin["itineraries"]
    end

    subgraph services["Service layer"]
        s_auth["auth service<br/>hashing, JWT, refresh rotation"]
        s_users["users service<br/>profile, preferences, deletion"]
        s_dest["destinations service<br/>list, search, detail, markers"]
        s_route["routing service<br/>matrix, fallback"]
        s_itin["itinerary service<br/>generate, re-time, persist"]
    end

    subgraph planner["planner package (pure Python)"]
        p_sched["Scheduler"]
        p_opt["Optimiser"]
    end

    subgraph routing["routing package"]
        g_client["OsrmClient (httpx2)"]
        g_est["FallbackEstimator"]
    end

    models["SQLAlchemy models + session"]
    importer["CSV import CLI"]

    r_auth --> s_auth
    r_users --> s_users
    r_dest --> s_dest
    r_routes --> s_route
    r_itin --> s_itin
    s_itin --> s_route
    s_itin --> p_opt
    p_opt --> p_sched
    s_route --> g_client
    s_route --> g_est
    s_auth --> models
    s_users --> models
    s_dest --> models
    s_itin --> models
    importer --> models
```

#### A3.2 Component responsibilities

| Component | Responsibilities | Must not |
|---|---|---|
| Routers | Endpoints, Pydantic schemas, current-user dependency, error mapping. | Contain business logic or SQL. |
| Auth service | Register; verify credentials (Argon2id, dummy verify for unknown emails); issue JWTs with `ver`; issue, rotate and revoke refresh tokens; detect reuse and revoke the family. | Log tokens or passwords. |
| Users service | Profile, preferences, password change (`token_version` + 1), account deletion. | Expose `password_hash`. |
| Destinations service | List with filter/search/pagination, details, markers with ETag. | Modify catalogue data. |
| Routing service | Given 2–21 points (and optionally only specific ordered pairs), return per pair raw drive minutes, distance, `route_exists` and source (`OSRM` or `ESTIMATED`), plus the engine status and the OSRM data version. Makes at most one OSRM Table request per call, with no retries; validates the whole response; uses the estimator for every leg when routing is disabled, unavailable or the response invalid, and per leg when a point snaps more than `ROUTING_MAX_SNAP_METERS` from the road network (§A6). | Accept more than 21 points; produce `ROUTES_API`; log coordinates, request or response bodies or OSRM messages; persist or cache results. |
| Itinerary service | Validate, load destinations, apply "trip starts today" rule, call routing and planner, persist, re-time edits reusing unchanged legs, ownership checks, optimistic locking. | Implement timing rules itself. |
| Planner — Scheduler | Times and violations for a fixed order; single source of timing rules. | Perform I/O. |
| Planner — Optimiser | Regret-2 construction + local search within a deterministic evaluation budget; honours the safety-abort hook by raising `PlannerAborted` (ITINERARY_ENGINE §7.4). | Perform I/O; read the clock; use randomness; return a partial or fallback plan. |
| CSV import CLI | Validate all rows; single-transaction upsert with preserve/`__CLEAR__` semantics (§B8); report missing slugs (deactivate only with `--deactivate-missing`); dry-run; print summary. | Run via HTTP; physically delete destinations. |

#### A3.3 Backend layout (created in Phase 1)

```
backend/
├── app/
│   ├── main.py            app factory, middleware, exception handlers
│   ├── core/              settings, security (hashing, JWT), logging, rate limiting
│   ├── api/v1/            routers
│   ├── schemas/           Pydantic models
│   ├── services/          auth, users, destinations, routing, itineraries
│   ├── planner/           pure scheduling + optimisation
│   ├── routing/           estimator, types (Phase 5); osrm_client (Phase 1.5)
│   ├── db/                engine/session, models
│   ├── reference.py       district codes and names
│   └── cli/               import_catalogue
├── migrations/            Alembic
├── tests/
├── static/destination-images/
├── .env.example
└── requirements.txt       pinned
```

#### A3.4 Technology choices

| Concern | Choice | Notes |
|---|---|---|
| Runtime | Python 3.13 (latest available 3.13.x patch release at setup), in a `venv` | Selected development version; exact patch recorded in the Phase 1 setup notes. |
| Web | FastAPI + Uvicorn | Run with `--proxy-headers --forwarded-allow-ips=<proxy>` behind a hosting proxy so rate limits see real client IPs. |
| Validation / settings | Pydantic v2, pydantic-settings | |
| ORM / migrations | SQLAlchemy 2.x (synchronous), Alembic | Sync endpoints run in FastAPI's thread pool. |
| Password hashing | Argon2id via `argon2-cffi` | argon2-cffi defaults (t=3, m=64 MiB, p=4); hashes with outdated parameters are upgraded on the next successful login. |
| JWT | PyJWT, HS256, explicit `algorithms=["HS256"]` | No issuer/audience claims: one service both issues and verifies tokens (§C2.2). |
| Email validation | `email-validator` (via Pydantic `EmailStr`) | Syntax only, no DNS lookups; special-use domains such as `.test` and `.localhost` are rejected. |
| Outbound HTTP | `httpx2` (sync client); one client per process, created in the lifespan. OSRM: connect 0.5 s, read 2.0 s, write 1.0 s, pool 0.5 s (approved defaults, subject to spikes S1 and S2); **no retries** (Phase 1.5) | Selected HTTP client for all outbound requests, including the OSRM client. Becomes a runtime dependency in Phase 1.5 only if spike S2 confirms it (DEVELOPMENT_PLAN Phase 6). `httpx2` is the maintained successor of `httpx`; it is already the backend's locked development dependency, and Starlette's `TestClient` deprecates the legacy `httpx` package in its favour. |
| Rate limiting | Database-backed fixed-window counters (`rate_limit_counters`, §B4.11, §C2.6, ADR-016) | Shared by all workers and instances using the same database; no process-local state. A `RateLimitStore` interface allows a Redis store later. |
| Request-body limit | Custom ASGI middleware (`app.core.body_limit`), 64 KB | Counts streamed bytes and rejects an oversized declared `Content-Length` on the first read. FastAPI's built-in `max_body_size` is not used: for a declared oversized length it returns plain text, bypassing the error envelope. |
| Testing | pytest, FastAPI `TestClient` (backed by `httpx2`), SQLite; `coverage` for the planner's line coverage (NFR-015) | OSRM client mocked (`httpx2.MockTransport`); no Docker or network. Optional live OSRM tests (`-m osrm`) run only when `OSRM_TEST_BASE_URL` is set. |

---

### A4. Android architecture

```mermaid
flowchart TB
    subgraph ui["UI layer"]
        act["Activities / Fragments<br/>XML, ViewBinding"]
        vm["ViewModels<br/>LiveData"]
    end
    subgraph datal["Data layer"]
        repo["Repositories<br/>Auth, Destination, Itinerary, Preferences"]
        net["Retrofit + OkHttp<br/>AuthInterceptor, single-flight TokenAuthenticator"]
        store["TokenStore<br/>Keystore AES-GCM + SharedPreferences"]
        files["Itinerary JSON file cache<br/>(FR-066)"]
    end
    maps["Map view<br/>(MapLibre Native, planned)"]

    act --> vm --> repo
    repo --> net
    repo --> store
    repo --> files
    act --> maps
```

- **Build and identity (Q-12):** package name and application ID `com.keralaexplorer.app`; AGP 9.5.3 with Gradle 9.6.0; `compileSdk` and `targetSdk` 37; Build Tools 36.0.0; `minSdk` 26; Java 17.
- **Pattern:** MVVM with AndroidX `ViewModel` + `LiveData`; repositories hide networking and storage.
- **Threading:** Retrofit `enqueue` callbacks or an `ExecutorService`; results posted to `LiveData`.
- **Networking:** Retrofit with Gson or Moshi (Phase 3). An interceptor adds the bearer token. The OkHttp `Authenticator` is **single-flight**: inside a lock it first checks whether the stored access token changed since the failed request was sent (another thread already refreshed) and, if so, retries with the new token; otherwise it performs one refresh. The refresh call goes through a separate OkHttp client without the authenticator. Refresh outcomes: **(1) invalid refresh token** — `401 REFRESH_TOKEN_INVALID` (unknown, expired, revoked or reused token; see the `/auth/refresh` errors in Part C) is unrecoverable: the client clears the stored tokens, the original request fails, and the app routes to login. **(2) Transient network failure** during the refresh (timeout, host unreachable, connection reset) keeps the stored tokens unchanged and returns a recoverable error to the caller, which shows the unreachable state with retry; a later request or retry refreshes again. **(3) Other refresh responses (DEVELOPMENT_PLAN Q-21, decided):** `429`, `503`, other `5xx`, and unexpected or unparseable responses keep the stored tokens and return a recoverable error to the caller; the app does not route to login. The caller sees the rate-limited error (`429 RATE_LIMITED`, with the `Retry-After` seconds) or the service-unavailable error (`503 SERVICE_BUSY` / `SERVICE_UNAVAILABLE`) where identifiable, otherwise an unexpected-response error. After a `429`, no refresh is attempted until `Retry-After` has elapsed (a missing or invalid value counts as 1 second): requests in that window fail at once with the rate-limited error, without calling `/auth/refresh`. **Loop prevention:** a refresh is never retried automatically; each original request triggers at most one refresh attempt; a request already retried by the authenticator is not retried again (its `401` is returned to the caller); and a refresh that fails while other requests wait for the lock counts as their attempt too, so they receive the same error without a new refresh. Tokens are cleared only on `401 REFRESH_TOKEN_INVALID` or a token-store decryption failure.
- **Token storage (Q-09 decided):** AES-GCM key generated in Android Keystore; encrypted tokens in private `SharedPreferences`. Jetpack Security `EncryptedSharedPreferences` is deprecated and not used (DEVELOPMENT_PLAN VF-24). Keystore keys are not backed up (VF-12), so the token preferences file must be excluded from both cloud backup and device-to-device transfer: `android:dataExtractionRules` (Android 12+, covers both) and `android:fullBackupContent` (Android 11 and lower) each exclude it. `android:allowBackup="false"` alone, as in the M1 manifest, is not sufficient, because on Android 12+ it does not govern device-to-device transfer (VF-25); the rules are added together with the token store in M2. Any decryption failure clears tokens and requires login.
- **Maps:** MapLibre Native for Android (implemented in Android milestone M4; not part of Phase 1.5). Tiles and styles come from OpenFreeMap (no API key; DEVELOPMENT_PLAN Q-05, Q-07); markers and clustering come from the app's own GeoJSON source built from `/destinations/markers`. **Implemented in M4:** `org.maplibre.gl:android-sdk-opengl` 13.8.0 (the latest plain release; the OpenGL ES build is used instead of the default Vulkan `android-sdk` for emulator compatibility; its OkHttp 4.12 dependency resolves to the app's OkHttp 5.5.1); style `https://tiles.openfreemap.org/styles/liberty`; GeoJSON clustering with a 50 px radius up to zoom 12, individual destinations from zoom 13; cluster counts use the style's "Noto Sans Bold" glyphs; tapping a cluster zooms to its expansion zoom, tapping a destination shows a summary card that opens the details. MapLibre's "(i)" attribution (OpenFreeMap, © OpenMapTiles, OpenStreetMap) stays enabled, with a dark tint and padding to a 48 dp touch target (NFR-011), and a separate, always-visible "© OpenStreetMap contributors" link to openstreetmap.org/copyright (48 dp touch target) satisfies NFR-024. The location permissions that MapLibre's library manifest adds are removed in the app manifest (`tools:node="remove"`) while FR-032 is deferred. The native library adds about 40 MB across four ABIs to the APK; ABI splits or an App Bundle are a Phase 10 decision. Itinerary days use numbered markers and straight connector lines (FR-033); road polylines are deferred. A visible, linked OpenStreetMap credit is shown wherever OSM-derived routing values or the map appear (NFR-024).
- **Offline copies (Should):** the last 5 opened itineraries are stored as JSON files in app-private storage and deleted on logout. No Room database in the MVP.
- **Selection:** persisted locally (SharedPreferences, list of IDs). *Implemented (Phase 4):* private file `destination_selection`, IDs in the order added, at most 20; guests can select too; it lasts for one session or one period of guest browsing: starting a session (login, registration) or ending one (logout, refresh token rejected) empties it, so it never passes between people on a shared device (a token refresh keeps it; implemented as a token-store wrapper, no per-account storage); names are resolved from `/destinations/markers`, and IDs no longer listed stay visible as such until removed.
- **Images:** Glide.

#### A4.1 Android ↔ backend contract

| Aspect | Rule |
|---|---|
| Base URL | Build-config per build type. Debug: `http://10.0.2.2:8000/api/v1/` (emulator). A configured LAN address for physical devices is not implemented; it is deferred together with physical-device testing. Release: `https://<host>/api/v1/`, read from the Gradle property `keralaExplorer.releaseApiBaseUrl`; the build fails if the value does not start with `https://` or does not end with `/`. Until a host is chosen (Q-08, Phase 10) the release value defaults to the placeholder `https://api.example.invalid/api/v1/`, which resolves nowhere. No milestone before Phase 10 distributes a release build, so the placeholder does not block M2. |
| Cleartext | Debug-only `network_security_config.xml` (debug source set) allowing cleartext to `10.0.2.2` only; the configured LAN address is added when physical-device testing is scheduled. Release builds have no network security config and set `usesCleartextTraffic="false"`: HTTPS only. |
| Local network permission (Android 17, API 37) | Apps targeting API 37 need the runtime permission `android.permission.ACCESS_LOCAL_NETWORK` (permission group `NEARBY_DEVICES`) to reach local-network addresses, including the emulator host alias `10.0.2.2`; without it, connections time out (DEVELOPMENT_PLAN VF-23). Only the debug manifest (`src/debug/AndroidManifest.xml`) declares it; release builds talk only to the public HTTPS host and never declare or request it. **When requested:** on API 37 and higher, if the build declares the permission and it is not granted, the entry screen requests it when it is first created (not again after a configuration change such as rotation), before its first backend call. M1: the server-status screen; from M2: the login screen. The system dialog describes it as finding and connecting to nearby devices. **Denial (M1, implemented):** the backend call still runs and fails as unreachable; the screen shows the unreachable state with a hint that local network access is turned off and can be allowed in Settings. Retry re-runs the backend check but does not request the permission again; the app does not crash. **Denial and re-request (M2, login screen):** after a denial, if `shouldShowRequestPermissionRationale()` returns `true`, the screen explains why the debug build needs local network access (to reach the development backend) and offers an action that requests the permission again, plus a cancel option; the re-request is made only from that user action. If it returns `false` after a denial, or the re-request is denied again, the screen shows the Settings hint. **Settings fallback:** the user allows "Nearby devices" in the app's permission settings and retries. **Platform behaviour (DEVELOPMENT_PLAN VF-26):** Android generally stops showing the system dialog after the user taps Deny more than once, but for `ACCESS_LOCAL_NETWORK` on Android 17 the platform can reset the denial count and allow further requests; what triggers the reset is not documented. The app therefore does not assume whether the dialog will appear: it re-requests only through the rationale path and treats a denied result as the Settings-fallback case. |
| Format | JSON, `snake_case`, dates `YYYY-MM-DD`, times `HH:MM` IST, timestamps UTC `Z`. |
| Errors | Error envelope; app maps `error.code` to string resources. |
| Versioning | Additive changes only in `/api/v1`; the app ignores unknown fields. |
| Time | Planning in Asia/Kolkata; Android `java.time` (API 26+). |

---

### A5. Key flows

#### A5.1 Authenticated request with single-flight refresh

```mermaid
sequenceDiagram
    autonumber
    participant T1 as Request 1
    participant T2 as Request 2
    participant AU as TokenAuthenticator
    participant B as Backend

    T1->>B: GET /itineraries (expired access)
    T2->>B: GET /users/me (expired access)
    B-->>T1: 401 TOKEN_EXPIRED
    B-->>T2: 401 TOKEN_EXPIRED
    T1->>AU: authenticate (acquires lock)
    AU->>B: POST /auth/refresh {refresh_token}
    B-->>AU: 200 new access + new refresh
    AU-->>T1: retry with new access
    T2->>AU: authenticate (waits for lock)
    AU-->>T2: token already changed, retry without refreshing
    T1->>B: GET /itineraries (new access)
    T2->>B: GET /users/me (new access)
```

#### A5.2 Itinerary generation

```mermaid
sequenceDiagram
    autonumber
    participant A as Android app
    participant I as Itinerary service
    participant R as Routing service
    participant G as OSRM (private)
    participant P as Planner
    participant D as Database

    A->>I: POST /api/v1/itineraries/generate
    I->>I: validate, load active destinations, apply today rule
    I->>R: matrix(start + N destinations)
    alt ROUTING_ENABLED and OSRM answers with a valid table
        R->>G: POST /table/v1/driving (≤ 21 locations, one request, no retry)
        G-->>R: durations, distances, snap distances, data_version
    else disabled, unavailable, timeout or invalid response
        R->>R: fallback estimates (source = ESTIMATED)
    end
    R-->>I: raw matrix with sources
    I->>P: plan(days, stops, buffered matrix, settings)
    P-->>I: days, unscheduled, issues
    I->>D: insert itinerary, days, stops (one transaction)
    I-->>A: 201 Itinerary
```

**Until Phase 6 is delivered** (owner decision, 5 December 2026; DEVELOPMENT_PLAN Phase 7): the routing service is implemented estimator-only behind the same `RoutingService.matrix()` interface, so only the "disabled" branch above exists and every leg is `ESTIMATED` (ITINERARY_ENGINE §5.3). The API and the app label these values as estimates; they are straight-line approximations, not road travel durations. Adding the OSRM client in Phase 6 changes no endpoint or schema.

#### A5.3 Schedule edit

```mermaid
sequenceDiagram
    autonumber
    participant A as Android app
    participant I as Itinerary service
    participant R as Routing service
    participant P as Scheduler
    participant D as Database

    A->>I: PUT /itineraries/{id}/schedule
    I->>D: load itinerary, check owner and version
    I->>I: reuse stored legs whose endpoints are unchanged
    I->>R: only the changed legs (one small matrix request or estimates)
    I->>P: schedule fixed order
    P-->>I: times, violations, issues
    I->>D: replace days and stops, version + 1
    I-->>A: 200 Itinerary
```

---

### A6. External services

| Service | Used by | Purpose | Key | Restrictions |
|---|---|---|---|---|
| OSRM Table service (self-hosted, Phase 1.5) | Backend only | Directed drive-time and distance matrix | None | `127.0.0.1` locally; private network in deployment; never reachable from the app or the internet. |
| Map tiles (MapLibre Native) | App (future) | Map, markers, connectors | Decided with the tile provider (DEVELOPMENT_PLAN Q-07) | Not part of Phase 1.5. |
| Play services location | App | Current location on demand | — | Runtime permission. |

Not used in the MVP: the OSRM `route` service (road polylines are a future enhancement), Google Routes API (superseded, ADR-017), Distance Matrix and Directions (Legacy), Places, Geocoding.

**OSRM conventions** (*approved for Phase 1.5*; verified against OSRM v26.11.0 on 25 November 2026, DEVELOPMENT_PLAN §B1; implementation gated by spikes S1 and S2; the operational values here and in §A3.4, §A7 and §C3 are approved defaults, subject to spikes S1 and S2):

**Server**
- **Image.** `ghcr.io/project-osrm/osrm-backend:v26.11.0-debian`, pinned by digest.
- **Command.** `osrm-routed --algorithm ch --max-table-size 21 --verbosity WARNING`, with `DISABLE_ACCESS_LOGGING=1` and the data volume mounted read-only.
- **`--max-table-size`.** OSRM is configured with `--max-table-size 21`. OSRM documents this as the maximum locations supported in a distance-table query, but its implementation checks that sources × destinations does not exceed 21² (441 cells); the option does not directly cap the total number of coordinates. The backend independently enforces at most 21 total locations, including the origin. A full table using 21 locations produces a 21 × 21 matrix (441 cells).

**Request**
- **Endpoint.** `POST /table/v1/driving` with `Content-Type: application/json`.
- **Body.** `coordinates` as `[longitude, latitude]` (6 decimal places), `sources` and `destinations` as sorted distinct indices (omitted for all pairs), `annotations: ["duration","distance"]`, `generate_hints: false`, `skip_waypoints: false`.
- **Not used.** `fallback_speed`, `scale_factor`, `radiuses`, `exclude` and `hints`.

**Response**
- **Cells.** `durations[i][j]` is source i → destination j in seconds; distances are in metres. A cell may be `null` (no route). i→j and j→i are independent.
- **Snap distance.** The waypoint `distance` is each point's snap distance.
- **Whole-response validation.** All of these must hold: `code` is `Ok`; the dimensions are exact; every cell is null or a finite, non-negative number within the plausibility bounds (distance ≤ 2,000,000 m, duration ≤ 172,800 s = 48 h); each cell's duration and distance are both null or both present; the waypoints are well formed. Any failure means `FAILED`, and every leg is estimated.
- **Per-leg rules.** A snap over `ROUTING_MAX_SNAP_METERS` makes the leg `ESTIMATED`. A null cell with good snaps is unreachable (`route_exists: false`, source `OSRM`). Otherwise the leg is `OSRM`.
- **Rounding.** Minutes are rounded up from exact `Decimal` seconds; metres are rounded half-up.
- **Engine status.** `OK`, `DISABLED` (no HTTP call), `UNAVAILABLE` (connect error, timeout or reset) or `FAILED` (any other outcome). It is logged but never returned to clients.

**Data and logging**
- **Routing data version.** `<replication timestamp>-<12 hex of SHA-256 of the canonical identity JSON>`. The identity covers the extract URL, replication timestamp and checksums, the image and its digest, the profile path and checksum, the algorithm and the arguments. It is passed to `osrm-extract --data_version` and returned by OSRM in every response, so the version reported always belongs to the data that produced the values. The manifest `routing-data.json` sits next to the prepared data.
- **Logging.** The OSRM INFO access log appends the POST body, coordinates included. `--verbosity WARNING` filters it out and `DISABLE_ACCESS_LOGGING=1` skips it. Spike S2 proves both, and any image change requires re-running it. The backend logs only engine status, HTTP status, an allow-listed OSRM `code`, latency, point count, leg counts and data version.
- **Ferries.** Ferries are allowed (car profile, nominal 5 km/h where untagged); their times are not schedules.

---

### A7. Cross-cutting concerns

| Concern | Approach |
|---|---|
| Configuration | Implemented so far: `APP_NAME`, `APP_ENV`, `API_V1_PREFIX`, `DATABASE_URL`, `DEBUG`, `JWT_SECRET_KEY` (**required**, ≥ 32 characters, no default — the application refuses to start without it), `JWT_ACCESS_TTL_MINUTES` (default 30), `REFRESH_TTL_DAYS` (default 30), `RATE_LIMIT_HMAC_KEY` (**required**, ≥ 32 characters, must differ from `JWT_SECRET_KEY`), ten `RATE_LIMIT_*` limits as `COUNT/SECONDS` (§C2.6) plus, *Phase 7*, `RATE_LIMIT_ITINERARY_GENERATE_USER` (`10/3600`) and `RATE_LIMIT_ITINERARY_SCHEDULE_USER` (`60/3600`), `PLANNER_SAFETY_TIMEOUT_SECONDS` (*Phase 7*, default 15, ITINERARY_ENGINE §7.4), `PASSWORD_HASH_CONCURRENCY` (default 4), `PASSWORD_HASH_WAIT_SECONDS` (default 2), `MAX_REQUEST_BODY_BYTES` (default 65536), `IMAGE_BASE_URL` (*Phase 1.4*, optional: absolute http(s) URL in printable ASCII; host a DNS name or IP address; valid port; path of unreserved characters without `.`/`..` segments; no credentials, query, fragment, backslash or `%`-escape; trailing `/` removed; `https` required when `APP_ENV=production`; unset → no image URLs; base for `image_ref`, §B4.5). Alembic loads only the database settings (`DatabaseSettings`), so migrations never need application secrets. Planned for Phase 1.5 (routing): `ROUTING_ENABLED` (default `false`), `OSRM_BASE_URL` (default `http://127.0.0.1:5000`; absolute http(s) URL validated with the same strictness as `IMAGE_BASE_URL`, empty path), `OSRM_PROFILE` (default `driving`), `OSRM_CONNECT_TIMEOUT_SECONDS` (default 0.5), `OSRM_READ_TIMEOUT_SECONDS` (default 2.0) — approved defaults, subject to spikes S1 and S2; `ROUTING_MAX_SNAP_METERS` (default 500), `RATE_LIMIT_ROUTES_USER` (`30/3600`, §C2.6). No routing secret exists; `GOOGLE_ROUTES_API_KEY`, `ROUTES_ENABLED` and `ROUTES_DAILY_ELEMENT_BUDGET` are withdrawn. Planned later: `TRAVEL_TIME_BUFFER_FACTOR`, `PLANNER_EVALUATION_BUDGET`, `PUBLIC_BASE_URL`, `TRUSTED_PROXY_IPS`. `.env.example` documents the implemented settings with placeholders only. |
| Routing limits | No daily budget (*removed in Phase 1.5*; OSRM has no per-request cost). Routing load is bounded by the 21-location limit, the per-user rate limit, the timeouts and the absence of retries. |
| Errors | Exception handlers produce the error envelope; unexpected errors logged with request ID, returned as 500 without internals. The health endpoint is exempt (§C3). |
| Logging | JSON logs: request ID, method, path, status, latency, user ID. No tokens, passwords, keys or coordinates. Implemented so far: every response carries a server-generated `X-Request-ID` (client-supplied values are ignored); the database engine uses `hide_parameters=True`, so bound values (password and token hashes, personal data) never appear in SQL logs or database exception messages; unexpected errors are logged by type with the request ID. Structured access logging is outstanding. *Phase 1.5:* routing logs carry outcome fields only (§A6), never coordinates, request or response bodies or OSRM `message` text. |
| Time | Local planning times IST (no DST); timestamps UTC. |
| Health | `GET /api/v1/health` checks database connectivity on every request; *Phase 1.5* adds an informational routing field that never changes the status code. Contract in §C3. |
| Trusted proxies | The application never reads `X-Forwarded-For`; it uses `request.client.host`. Behind a reverse proxy, Uvicorn must run with `--proxy-headers --forwarded-allow-ips=<proxy IPs or CIDRs>` (or `FORWARDED_ALLOW_IPS`). Uvicorn then takes the right-most untrusted `X-Forwarded-For` entry, and only for connections from those addresses. **Never `*`**: Uvicorn then trusts any peer and takes the left-most, client-chosen entry, letting clients pick their rate-limit identity. Uvicorn's default trusts only `127.0.0.1` and `::1`, which is correct for a proxy on the same host. Without the setting, a remote proxy makes every client share the proxy's address (one shared limit). No deployment configuration exists in the repository yet (Phase 10). |
| Password hashing capacity | A bounded semaphore allows `PASSWORD_HASH_CONCURRENCY` concurrent Argon2 operations per process (each uses ~64 MiB). A request waits at most `PASSWORD_HASH_WAIT_SECONDS` for a slot, then gets `503 SERVICE_BUSY` with `Retry-After: 1`; verification is never skipped. Permits are released in `finally`. Slots are reentrant per thread: the guarded login holds one slot across its rate-limit checks, verification and hash upgrade. The dummy hash for unknown-email logins is computed at start-up. |
| Start-up and database availability | Settings are validated first: a malformed `DATABASE_URL` (or another invalid setting) raises a configuration error and the application does not start. The lifespan handler then creates the engine and session factory and runs the same connectivity check as the health endpoint (`SELECT 1` on a pooled connection). If the database is unavailable, a warning is logged and start-up continues; the health endpoint reports `503` until the database becomes reachable. The status is never cached, so once the database recovers the next health check returns `200`. On shutdown the engine is disposed. |

---

### A8. Local development

```mermaid
flowchart LR
    subgraph dev["Developer machine (Windows)"]
        studio["Android Studio<br/>emulator"]
        vscode["VS Code"]
        venv["Python venv<br/>uvicorn --reload :8000"]
        sqlite[("backend/dev.db")]
        envf[".env (untracked)"]
    end
    phone["Physical phone<br/>(optional)"]
    osrm["OSRM container (Docker)<br/>127.0.0.1:5000, only if ROUTING_ENABLED"]

    studio -- "http://10.0.2.2:8000" --> venv
    phone -- "http://LAN-IP:8000 (debug)" --> venv
    vscode --> venv
    venv --> sqlite
    envf --> venv
    venv -.->|"HTTP POST"| osrm
```

- `ROUTING_ENABLED=false` by default: development and tests use the estimator and need no Docker.
- **OSRM (Phase 1.5, optional locally).** The `osrm/` folder holds `docker-compose.yml` (image pinned by digest, port published as `127.0.0.1:5000:5000`, data mounted read-only) and `prepare.ps1`.
  - `prepare.ps1` runs manually. It checks the image digest, downloads the Geofabrik India Southern Zone extract with its `.md5` and `state.txt` (aborting if the extract changed mid-download or the checksum fails), runs `osrm-extract --data_version <version>` and `osrm-contract`, writes `routing-data.json` and prints the `OSRM_DATASET` line for the untracked `osrm/.env`.
  - `osrm/data/`, `osrm/.env` and `*.osm.pbf` are untracked. The previous data folder is kept for rollback.
  - The extract is accepted only after spike S1 has measured memory, disk and time on the development machine and confirmed Kerala coverage (DEVELOPMENT_PLAN Phase 6).
- Bind to `127.0.0.1` unless testing from a physical device.
- **Android emulator (API 37):** the debug app reaches the backend at `http://10.0.2.2:8000` only after the local network permission ("Nearby devices") is granted (§A4.1). M2 acceptance runs on the emulator only; physical-device and LAN testing are deferred.
- **Short access-token lifetime for refresh testing:** the owner sets `JWT_ACCESS_TTL_MINUTES` (minimum 1) in their local `backend/.env`. Automated tests use mocks and do not depend on backend rate-limit settings.
- `dev.db` is untracked and reproducible from migrations + CSV import.

**Backend setup and start (Windows, from the `backend/` directory):**

```
py -3.13 -m venv .venv
.venv\Scripts\python -m pip install -r requirements-dev.txt
.venv\Scripts\python -m pip install -e . --no-deps
copy .env.example .env      (then set JWT_SECRET_KEY and RATE_LIMIT_HMAC_KEY)
.venv\Scripts\alembic upgrade head
.venv\Scripts\python -m uvicorn app.main:create_app --factory --reload
```

- The catalogue is imported from the repository-root `data/` folder with `.venv\Scripts\python -m app.cli.import_catalogue --data-dir ..\data --dry-run --report <path outside data\>` (review the report against §B8.5), then without `--dry-run` using the same files (§B8.7; database settings only). Real data is imported only under the curation guide `data/CURATION_GUIDE.md`.
- Expired rate-limit windows are deleted by `.venv\Scripts\python -m app.cli.cleanup_rate_limits` (database settings only; safe any time). Run it from a scheduler, e.g. hourly, in any long-running deployment; expired windows never affect limiting, they only take space.
- `.venv\Scripts\alembic upgrade head` creates or updates the database schema and must be run before first start and after pulling new migrations. Alembic reads `DATABASE_URL` from the same settings as the application (default `backend/dev.db`).
- The application **does not create database tables at start-up** (no `create_all()`); the schema is owned by Alembic migrations (ADR-004). Start-up only checks connectivity (§A7), and the health endpoint reports database reachability, not schema presence — an unmigrated database still returns `200`.

---

### A9. Future deployment

```mermaid
flowchart LR
    phone["Android app<br/>(release)"]
    subgraph host["Managed hosting (TBD)"]
        tls["HTTPS termination"]
        appc["FastAPI container"]
        secrets["Secret store"]
    end
    pg[("Managed PostgreSQL")]
    obj["Object storage<br/>destination images"]
    osrm["OSRM container<br/>(private network)"]

    phone -- "HTTPS" --> tls --> appc
    secrets --> appc
    appc --> pg
    phone -- "HTTPS images" --> obj
    appc --> osrm
```

- One application container, one region (India preferred), plus one private OSRM container (memory estimated at about 1 GB or more; measured in spike S1). Rate-limit counters already live in the application database (`rate_limit_counters`, ADR-016), so additional application instances using the same database share them without change; the daily budget counter no longer exists (removed in Phase 1.5, ADR-017).
- PostgreSQL via the same migrations; CSV import re-run.
- Images move to project-controlled object storage or CDN; `image_ref` stays a relative path and only `IMAGE_BASE_URL` changes (decided in Phase 1.4, DEVELOPMENT_PLAN Q-04). Image display never depends on a third-party image host.
- **Edge rate limiting is required before public deployment.** Public catalogue `GET` endpoints have no application-level limiter (§C2.6); the reverse proxy or edge (for example `limit_req` or a CDN/WAF rule) must limit them per client IP before the backend is exposed publicly. Response times and request volume are monitored; an application-level limit is reconsidered only if real abuse is observed.
- OSRM has no authentication: it runs on a private network with no public port, with the logging flags of §A6. The reverse proxy must not log request bodies. Routing data is prepared with `prepare.ps1` and its version recorded (DEVELOPMENT_PLAN §B6).

---

## Part B — Database design

| Item | Value |
|---|---|
| Engines | SQLite 3 (development) → PostgreSQL (deployment) |
| Access | SQLAlchemy 2.x ORM; schema changes only through Alembic migrations |
| Scope | MVP schema: **10 product tables + 1 operational table (`rate_limit_counters`), 11 tables total**. *Planner 1.2 (23 December 2026)* adds an eleventh product table, `destination_known_closures` (§B4.7a, §B11), for **12 tables in total** |

### B1. Design principles

1. **Portable types only** — integer, varchar, text, boolean, date, time, timestamp, float, JSON. No PostgreSQL-only types (arrays, `tsvector`, native enums) and no reliance on SQLite dynamic typing.
2. **Enumerations as `VARCHAR` + `CHECK`** via `sqlalchemy.Enum(..., native_enum=False, create_constraint=True)`.
3. **Uncertainty is data** — unknown is `NULL` or an explicit `UNKNOWN` status, never a guess (§B5).
4. **Catalogue rows are never deleted** — destinations are deactivated so itineraries keep valid foreign keys.
5. **User data cascades** — deleting a user deletes everything they own.
6. **SQLite specifics handled in code** — `PRAGMA foreign_keys = ON` on every application connection (SQLAlchemy `connect` listener); WAL journal mode. Alembic migrations run with foreign keys off (SQLite batch operations rebuild tables) and finish with `PRAGMA foreign_key_check`.

**PostgreSQL verification (Phase 10).** Migrations already render for PostgreSQL offline (tested). Against a real server, verify: the full test suite; `alembic check` reports no drift; `TIME` and `DATE` comparisons in CHECK constraints (stored as text on SQLite, native on PostgreSQL); `timestamptz` round-trips through `UTCDateTime`; server defaults (`true`, `'[]'`, `'09:00:00.000000'`); composite foreign-key behaviour; and query plans for the foreign-key lookups in §B7.
7. **No table without an MVP reader and writer.** Fixed reference lists live in code; derived values are computed, not stored, unless the list view needs them.

#### Conventions

| Item | Convention |
|---|---|
| Table names | `snake_case`, plural |
| Primary keys | `id INTEGER` auto-increment; junction tables use composite keys |
| Timestamps | `created_at`, `updated_at` in UTC |
| Local times | `TIME` columns hold IST wall-clock times |
| Days of week | ISO: 1 = Monday … 7 = Sunday |
| Money | `INTEGER` whole rupees (INR) |
| Coordinates | `FLOAT` decimal degrees, WGS 84 |
| Durations / distances | `INTEGER` minutes / metres |

---

### B2. Entity-relationship diagram

```mermaid
erDiagram
    USERS ||--o{ REFRESH_TOKENS : "holds"
    USERS ||--o{ USER_PREFERRED_CATEGORIES : "prefers"
    CATEGORIES ||--o{ USER_PREFERRED_CATEGORIES : "preferred in"
    CATEGORIES ||--o{ DESTINATIONS : "primary category of"
    DESTINATIONS ||--|{ DESTINATION_CATEGORIES : "classified by"
    CATEGORIES ||--o{ DESTINATION_CATEGORIES : "classifies"
    DESTINATIONS ||--o{ DESTINATION_OPENING_HOURS : "opens during"
    DESTINATIONS ||--o{ DESTINATION_KNOWN_CLOSURES : "known closed on"
    USERS ||--o{ ITINERARIES : "owns"
    ITINERARIES ||--|{ ITINERARY_DAYS : "consists of"
    ITINERARIES ||--|{ ITINERARY_STOPS : "requests"
    ITINERARY_DAYS |o--o{ ITINERARY_STOPS : "schedules"
    DESTINATIONS ||--o{ ITINERARY_STOPS : "visited as"

    USERS {
        int id PK
        string email UK "lower-cased"
        string password_hash "Argon2id"
        string display_name
        int token_version "bumped on password change"
        string pace
        time default_day_start_time
        time default_day_end_time
        datetime questionnaire_completed_at
        datetime created_at
        datetime updated_at
    }
    REFRESH_TOKENS {
        int id PK
        int user_id FK
        string token_hash UK "SHA-256 hex"
        string family_id
        datetime created_at
        datetime expires_at
        datetime revoked_at
    }
    USER_PREFERRED_CATEGORIES {
        int user_id PK, FK
        int category_id PK, FK
    }
    CATEGORIES {
        int id PK
        string code UK
        string name
        int default_visit_minutes
        int display_order
    }
    DESTINATIONS {
        int id PK
        string slug UK "stable CSV key"
        string name
        string short_description
        text description
        string district "one of 14 codes"
        int primary_category_id FK
        float latitude
        float longitude
        int typical_visit_minutes "NULL = category default"
        string opening_hours_status
        string entry_fee_status
        int entry_fee_domestic_adult_inr
        int entry_fee_foreign_adult_inr
        text notes
        string image_ref
        string image_attribution
        string image_licence
        string source_name
        string source_url
        date last_verified_on "NULL = never verified"
        boolean is_active
        datetime created_at
        datetime updated_at
    }
    DESTINATION_CATEGORIES {
        int destination_id PK, FK
        int category_id PK, FK
    }
    DESTINATION_OPENING_HOURS {
        int id PK
        int destination_id FK
        int day_of_week "1 = Mon ... 7 = Sun"
        time open_time
        time close_time
    }
    DESTINATION_KNOWN_CLOSURES {
        int id PK
        int destination_id FK
        int day_of_week "1 = Mon ... 7 = Sun"
        string evidence_ids "pipe-separated evidence-log IDs"
    }
    ITINERARIES {
        int id PK
        int user_id FK
        string title
        date start_date
        date end_date
        string start_location_label
        float start_latitude
        float start_longitude
        string trip_style
        string pace
        string feasibility_status
        string algorithm_version
        int version "optimistic lock"
        datetime created_at
        datetime updated_at
    }
    ITINERARY_DAYS {
        int id PK
        int itinerary_id FK
        int day_number
        date date
        time day_start_time
        time day_end_time
        int return_travel_minutes
        int return_drive_minutes
        int return_distance_meters
        string return_duration_source
        json issues
    }
    ITINERARY_STOPS {
        int id PK
        int itinerary_id FK
        int itinerary_day_id FK "NULL when unscheduled"
        int destination_id FK
        string priority
        string status
        int sequence_number
        time arrival_time
        int wait_minutes
        time visit_start_time
        time departure_time
        int visit_minutes
        int visit_minutes_override
        int travel_minutes_from_previous
        int drive_minutes_from_previous
        int distance_meters_from_previous
        string travel_duration_source
        string unscheduled_reason
        json issues
    }
    RATE_LIMIT_COUNTERS {
        string scope PK
        string subject_hmac PK "HMAC-SHA256 hex"
        bigint window_start PK "Unix seconds"
        bigint window_end
        int count
    }
```

---

### B3. Table review and justification

| # | Table | Why it is needed in the MVP | Audit outcome |
|---|---|---|---|
| 1 | `users` | Accounts (FR-001–007); now also holds 1:1 travel preferences. | **Modified** — absorbed `travel_preferences`; removed `is_active`, `last_login_at`; replaced `password_changed_at` with `token_version`. |
| 2 | `refresh_tokens` | Server-side revocation and rotation (FR-003, FR-004, ADR-010). | **Modified** — removed `replaced_by_id` and `issued_at` (unused by any rule). |
| 3 | `user_preferred_categories` | Many-to-many preferred categories with FK integrity (FR-010, FR-024). | Retained. |
| 4 | `categories` | Filter target; holds curator-editable default visit durations used by the planner. | Retained. |
| 5 | `destinations` | Catalogue (FR-020–026). | **Modified** — `district` is a checked code instead of an FK; `primary_category_id` replaces a partial unique index; three free-text notes merged into `notes`. |
| 6 | `destination_categories` | Many-to-many categories for filtering. | **Modified** — `is_primary` removed (now `destinations.primary_category_id`). |
| 7 | `destination_opening_hours` | Weekly, possibly split hours; core planner input. | Retained. |
| 8 | `itineraries` | Saved plans (FR-055, FR-060–067). | **Modified** — removed `travel_mode`, default day times, meal-break and travel-cap fields, stored totals and `generated_at`. |
| 9 | `itinerary_days` | Per-day windows and `BASE_CAMP` return leg. | **Modified** — removed meal-break fields and stored `finish_time`; added `return_duration_source`. |
| 10 | `itinerary_stops` | Every requested destination with its schedule or unscheduled reason. Leg values are stored so edits re-request only changed legs (NFR-009). | Retained. |
| 11 | `rate_limit_counters` | Rate-limit state shared by all workers (§C2.6, ADR-016). Operational, not product data. | **Added** in Phase 1.3.1 (migration `4dbfc1ccb262`). |
| 12 | `destination_known_closures` | Weekly closing days stated by a cited external source. They are kept apart from opening hours, so a known closure never makes unverified hours look verified (§B4.7a, §B5). Planner input from `regret2-lns-1.2`. | **Added** for Planner 1.2 (migration `b3e9f2a71c58`, §B11). |
| — | `travel_preferences` | 1:1 with users, no independent lifecycle. | **Removed** — merged into `users`. |
| — | `districts` | Fixed list of 14 values; never edited. | **Removed** — `CHECK` constraint plus a constant in code; `GET /districts` serves the constant. |
| — | `travel_time_cache` | Whether stored OSM-derived travel values form an ODbL Derivative Database is unresolved (DEVELOPMENT_PLAN Q-03); MVP volume low. Phase 1.5 stores and caches no routing results. | **Removed from MVP** — reconsider in Phase 1.6 or later only if Q-03 permits. |
| — | `import_runs` | Audit log of imports. | **Removed** — the import prints a summary; Git history records CSV changes. |

---

### B4. Entities

`NN` = NOT NULL.

#### B4.1 `users`

| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | INTEGER | PK | |
| email | VARCHAR(254) | NN, UNIQUE | Trimmed and lower-cased before storage. |
| password_hash | VARCHAR(255) | NN | Argon2id encoded hash. |
| display_name | VARCHAR(60) | NN | 1–60 characters after trimming. |
| token_version | INTEGER | NN, default 0 | Copied into each access token (`ver` claim); incremented on password change, which invalidates all outstanding access tokens exactly. |
| pace | VARCHAR(10) | NN, CHECK IN (`RELAXED`,`MODERATE`,`PACKED`), default `MODERATE` | Preference. |
| default_day_start_time | TIME | NN, default 09:00 | Preference. |
| default_day_end_time | TIME | NN, default 18:00 | CHECK `default_day_start_time < default_day_end_time`. |
| questionnaire_completed_at | TIMESTAMP | NULL | NULL = questionnaire not completed. |
| created_at, updated_at | TIMESTAMP | NN | |

#### B4.2 `refresh_tokens`

| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | INTEGER | PK | |
| user_id | INTEGER | NN, FK → users ON DELETE CASCADE | |
| token_hash | CHAR(64) | NN, UNIQUE | SHA-256 of the opaque token. |
| family_id | VARCHAR(36) | NN | UUID shared by all tokens from one login; reuse of a revoked token revokes the family. |
| created_at, expires_at | TIMESTAMP | NN | |
| revoked_at | TIMESTAMP | NULL | Set on rotation, logout, password change or reuse detection. |

Expired and revoked rows older than 30 days are purged by a maintenance command.

#### B4.3 `user_preferred_categories`

`user_id` (PK, FK → users ON DELETE CASCADE), `category_id` (PK, FK → categories ON DELETE RESTRICT).

#### B4.4 `categories` (loaded from `data/categories.csv`)

| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | INTEGER | PK | |
| code | VARCHAR(30) | NN, UNIQUE, pattern `^[A-Z][A-Z_]*$` | Full pattern validated by the importer; the database enforces upper case (§B4.10). |
| name | VARCHAR(50) | NN | |
| default_visit_minutes | INTEGER | NN, CHECK 15–480 | Planning assumption (DEVELOPMENT_PLAN A-07). |
| display_order | INTEGER | NN, default 0 | |

Proposed codes: `BEACH`, `BACKWATER`, `HILL_STATION`, `WILDLIFE` (display name "Wildlife & Nature"), `WATERFALL`, `LAKE_DAM`, `PARK_GARDEN`, `HERITAGE`, `MUSEUM`, `PLACE_OF_WORSHIP`, `ART_CULTURE`, `PLANTATION`, `ADVENTURE`. Categories are data (`categories.csv`), not migrations; the list is flat (no hierarchy). A destination's "type" is its primary category; there is no separate type column.

Approved defaults (DEVELOPMENT_PLAN A-07, 4 December 2026) — provisional planning assumptions, not measured visit times; the values themselves live in `data/categories.csv`:

| Order | Code | Name | Default visit (min) |
|---|---|---|---|
| 1 | `BEACH` | Beach | 90 |
| 2 | `BACKWATER` | Backwaters | 120 |
| 3 | `HILL_STATION` | Hill Station | 120 |
| 4 | `WILDLIFE` | Wildlife & Nature | 180 |
| 5 | `WATERFALL` | Waterfall | 60 |
| 6 | `LAKE_DAM` | Lake & Dam | 60 |
| 7 | `PARK_GARDEN` | Park & Garden | 60 |
| 8 | `HERITAGE` | Heritage Site | 60 |
| 9 | `MUSEUM` | Museum | 60 |
| 10 | `PLACE_OF_WORSHIP` | Place of Worship | 30 |
| 11 | `ART_CULTURE` | Art & Culture | 90 |
| 12 | `PLANTATION` | Plantation | 90 |
| 13 | `ADVENTURE` | Adventure | 120 |

Defaults are catalogue data, not planner configuration: changing them does not change `PlannerConfig`, the algorithm fingerprint or the Phase 5 benchmark corpus.

#### B4.5 `destinations`

| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | INTEGER | PK | |
| slug | VARCHAR(100) | NN, UNIQUE, pattern `^[a-z0-9]+(-[a-z0-9]+)*$` | Stable natural key for import; never reused. Full pattern validated by the importer; the database enforces lower case (§B4.10). |
| name | VARCHAR(150) | NN | |
| short_description | VARCHAR(300) | NN | Original, neutral text approved by a curator (see `description`). |
| description | TEXT | NULL | Original, neutral text approved by a curator, who is accountable for every factual claim and has checked each against a permitted source recorded in the curation evidence log; drafting aids, including AI tools, may be used. No copied or closely paraphrased source text, promotional language or unsupported claims. Never generated automatically at import or in the application. |
| district | VARCHAR(20) | NN, CHECK IN the 14 district codes | `THIRUVANANTHAPURAM`, `KOLLAM`, `PATHANAMTHITTA`, `ALAPPUZHA`, `KOTTAYAM`, `IDUKKI`, `ERNAKULAM`, `THRISSUR`, `PALAKKAD`, `MALAPPURAM`, `KOZHIKODE`, `WAYANAD`, `KANNUR`, `KASARAGOD`. Display names live in a code constant. |
| primary_category_id | INTEGER | NN, FK → categories ON DELETE RESTRICT | Drives the visit-duration default and marker icon. Must also appear in `destination_categories` (importer rule). |
| latitude | FLOAT | NN, CHECK −90–90 | Production-quality target: the practical public visitor access point with traced, permitted provenance (DEVELOPMENT_PLAN Q-02; curation guide), not a centroid. **Prototype catalogue** (Q-02 as amended 5 December 2026): a representative point — the visitor entrance when reliably available, otherwise a defensible point at or within the attraction — from an acceptable source; when it may not be the entrance, `notes` says the position is approximate. The column does not record which kind of point is stored (the curation evidence log does), and no schema change is needed to replace a representative point with an entrance point later. At most 6 decimal places; the digits stored are those the source gives and do not indicate accuracy. Importer also enforces the Kerala bounding box (§B6). |
| longitude | FLOAT | NN, CHECK −180–180 | |
| location_text | VARCHAR(200) | NULL | *Phase 1.4.* Human-readable location ("Near Munnar town"). Not a geocoded address. |
| typical_visit_minutes | INTEGER | NULL, CHECK 10–600 | NULL → category default + `VISIT_DURATION_DEFAULTED`. |
| opening_hours_status | VARCHAR(12) | NN, CHECK IN (`VERIFIED`,`UNVERIFIED`,`UNKNOWN`,`ALWAYS_OPEN`), default `UNKNOWN` | §B5. |
| entry_fee_status | VARCHAR(8) | NN, CHECK IN (`FREE`,`PAID`,`VARIES`,`UNKNOWN`), default `UNKNOWN` | |
| entry_fee_domestic_adult_inr | INTEGER | NULL, CHECK ≥ 0 | Only when `PAID`, and only when the source states this visitor class (§B5). |
| entry_fee_foreign_adult_inr | INTEGER | NULL, CHECK ≥ 0 | Only when `PAID`, and only when the source states this visitor class (§B5). |
| notes | TEXT | NULL | Curator notes: seasonal closures, fee details, dress codes — each with its source. Seasonal closures exist **only** here (ITINERARY_ENGINE L-04); the planner does not read them. |
| website_url | VARCHAR(500) | NULL | *Phase 1.4.* Official website; `https://` only. Not provenance. |
| image_ref | VARCHAR(500) | NULL | Relative path of a file in application-controlled image storage (`static/destination-images/` in development, project object storage later), resolved against `IMAGE_BASE_URL`. Never an external URL; where the image came from is `image_source_url`. |
| image_attribution | VARCHAR(300) | NULL | Required with `image_ref`. |
| image_licence | VARCHAR(100) | NULL | Required with `image_ref`. |
| image_alt_text | VARCHAR(200) | NULL | *Phase 1.4.* Accessibility text (Android content description). Required with `image_ref` (importer). |
| image_source_url | VARCHAR(500) | NULL | *Phase 1.4.* Page stating the image's author and licence — external provenance only, never used to display the image; `https://` only; never a Google host. Required with `image_ref` (importer). |
| source_name | VARCHAR(200) | NN | Mandatory provenance: the **primary** source for the record. |
| source_url | VARCHAR(500) | NULL | `https://` only; never a Google Maps or other Google URL (§B6). |
| source_retrieved_on | DATE | NULL | *Phase 1.4.* Date the primary source was consulted ("date collected"). Required by the importer for new records; NULL only for records that predate the column. Not in the future. |
| last_verified_on | DATE | NULL | NULL = never verified; not in the future. Independent of `source_retrieved_on`: a cited source or URL does **not** make a record verified. |
| is_active | BOOLEAN | NN, default true | Inactive ≠ deleted: inactive rows stay in the table and in itineraries. |
| name_key | TEXT | NN, CHECK `name_key <> ''` | *Phase 1.4, internal.* `fold(name)` (§B7.1). Sort key and duplicate key. Never exposed. Unbounded type because folding can lengthen text; the importer bounds it to 300 characters (§B7.1 "Length"). |
| search_text | TEXT | NN, CHECK `search_text <> ''` | *Phase 1.4, internal.* Folded searchable text (§B7.1). Never exposed. |
| created_at, updated_at | TIMESTAMP | NN | |

Table CHECKs:
- `entry_fee_status = 'PAID' OR (entry_fee_domestic_adult_inr IS NULL AND entry_fee_foreign_adult_inr IS NULL)`
- `image_ref IS NULL OR (image_attribution IS NOT NULL AND image_licence IS NOT NULL)`
- `opening_hours_status <> 'VERIFIED' OR last_verified_on IS NOT NULL`
- *Phase 1.4:* `name_key <> ''`, `search_text <> ''`

The image-path, image alt-text, image source-URL, https and Google-host rules are importer rules, not database CHECKs, consistent with the existing `source_url` rule and because rows that predate the columns cannot be given truthful values by a migration. `name_key` and `search_text` are derived values stored because the list view sorts and searches on them (§B1 principle 7); only the importer and the migration write them.

#### B4.6 `destination_categories`

`destination_id` (PK, FK → destinations ON DELETE CASCADE), `category_id` (PK, FK → categories ON DELETE RESTRICT). Holds **all** categories of a destination, including the primary one.

#### B4.7 `destination_opening_hours`

| Column | Type | Constraints |
|---|---|---|
| id | INTEGER | PK |
| destination_id | INTEGER | NN, FK → destinations ON DELETE CASCADE |
| day_of_week | SMALLINT | NN, CHECK 1–7 |
| open_time | TIME | NN |
| close_time | TIME | NN, CHECK `open_time < close_time` (no intervals crossing midnight) |

`UNIQUE (destination_id, day_of_week, open_time)`, named `uq_destination_opening_hours_destination_day_open`. Multiple rows per day = split hours. Non-overlap enforced by the importer.

#### B4.7a `destination_known_closures` (Planner 1.2)

*Added 23 December 2026 (migration `b3e9f2a71c58`, §B11).* One row per destination and weekday on which a cited external source states that the destination is closed every week (for example "Holidays: Monday"). The table is independent of `opening_hours_status` and of `destination_opening_hours`. A known closure records only that the destination is closed on that weekday. It does not verify, complete or replace the opening hours, and it never changes `opening_hours_status` or `last_verified_on`.

| Column | Type | Constraints |
|---|---|---|
| id | INTEGER | PK |
| destination_id | INTEGER | NN, FK → destinations ON DELETE CASCADE |
| day_of_week | SMALLINT | NN, CHECK 1–7 (Monday = 1), named `ck_destination_known_closures_day_of_week_range` |
| evidence_ids | VARCHAR(200) | NN, CHECK `evidence_ids <> ''`, named `ck_destination_known_closures_evidence_ids_not_empty`. Pipe-separated evidence-log IDs, for example `EV-0144\|EV-0146` |

`UNIQUE (destination_id, day_of_week)`, named `uq_destination_known_closures_destination_day`: a weekday is recorded at most once per destination. A destination has zero or more rows. The ORM relationship `Destination.known_closures` uses cascade `all, delete-orphan` with `passive_deletes` and is ordered by `day_of_week`; deleting a destination deletes its closures. Only the importer writes rows (§B8.2, §B8.3).

The importer, not the database, enforces the remaining rules (§B6). Every cited evidence ID must meet the evidence requirements of §B8.2. A destination with `ALWAYS_OPEN` hours cannot have a known closure. A weekday cannot have both a known closure and opening-hours rows. Destinations without known closures behave exactly as before.

#### B4.8 `itineraries`

| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | INTEGER | PK | |
| user_id | INTEGER | NN, FK → users ON DELETE CASCADE | Ownership. |
| title | VARCHAR(100) | NN | |
| start_date, end_date | DATE | NN, CHECK `start_date <= end_date` | ≤ 14 days (API-validated). |
| start_location_label | VARCHAR(120) | NN | |
| start_latitude, start_longitude | FLOAT | NN | |
| trip_style | VARCHAR(10) | NN, CHECK IN (`BASE_CAMP`,`TOURING`) | |
| pace | VARCHAR(10) | NN, CHECK IN (`RELAXED`,`MODERATE`,`PACKED`) | Needed to re-time edits consistently. |
| feasibility_status | VARCHAR(25) | NN, CHECK IN (`FEASIBLE`,`FEASIBLE_WITH_WARNINGS`,`INFEASIBLE`) | Stored for the list view. |
| algorithm_version | VARCHAR(40) | NN | Algorithm ID + planner-config fingerprint, e.g. `regret2-ls-1.0+3f9a1b2c` (ITINERARY_ENGINE §7.4). |
| version | INTEGER | NN, default 1 | Optimistic lock (FR-067). |
| created_at, updated_at | TIMESTAMP | NN | |

Travel mode is always `DRIVE` in the MVP and is not stored. Totals (travel minutes, distance, stop counts) are computed when the itinerary is read.

#### B4.9 `itinerary_days`

| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | INTEGER | PK | |
| itinerary_id | INTEGER | NN, FK → itineraries ON DELETE CASCADE | |
| day_number | SMALLINT | NN, CHECK ≥ 1 | `UNIQUE (itinerary_id, day_number)`. |
| date | DATE | NN | `start_date + day_number − 1` (service-enforced). |
| day_start_time, day_end_time | TIME | NN, CHECK start < end | |
| return_travel_minutes | INTEGER | NULL | `BASE_CAMP` only; buffered. |
| return_drive_minutes | INTEGER | NULL | `BASE_CAMP` only; raw. |
| return_distance_meters | INTEGER | NULL | |
| return_duration_source | VARCHAR(10) | NULL, CHECK `ck_itinerary_days_return_duration_source` IN (`ROUTES_API`,`ESTIMATED`,`OSRM`) from Phase 1.5 (§B10) | New values are `OSRM` or `ESTIMATED`; `ROUTES_API` is legacy, read-only, never written or relabelled. |
| issues | JSON | NN, default `[]` | Day-level issue codes (ITINERARY_ENGINE §4.4). |

Constraints:
- `UNIQUE (itinerary_id, day_number)`.
- `UNIQUE (id, itinerary_id)` — target of the composite foreign key from `itinerary_stops` (§B4.10). `id` alone is already unique; this constraint exists only so the pair can be referenced.

#### B4.10 `itinerary_stops`

One row per requested destination, scheduled or not.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | INTEGER | PK | |
| itinerary_id | INTEGER | NN, FK → itineraries ON DELETE CASCADE | |
| itinerary_day_id | INTEGER | NULL; composite FK `(itinerary_day_id, itinerary_id)` → `itinerary_days(id, itinerary_id)` ON DELETE CASCADE | NULL when unscheduled. See constraints below. |
| destination_id | INTEGER | NN, FK → destinations ON DELETE RESTRICT | |
| priority | VARCHAR(6) | NN, CHECK IN (`HIGH`,`NORMAL`) | |
| status | VARCHAR(11) | NN, CHECK IN (`SCHEDULED`,`UNSCHEDULED`) | |
| sequence_number | SMALLINT | NULL, CHECK ≥ 1 | |
| arrival_time, visit_start_time, departure_time | TIME | NULL | Scheduler output. |
| wait_minutes | SMALLINT | NULL, ≥ 0 | |
| visit_minutes | SMALLINT | NULL, CHECK 10–600 | Effective duration. |
| visit_minutes_override | SMALLINT | NULL, CHECK 10–600 | User edit. |
| travel_minutes_from_previous | SMALLINT | NULL, ≥ 0 | Buffered. |
| drive_minutes_from_previous | SMALLINT | NULL, ≥ 0 | Raw; reused on edit when the leg is unchanged. |
| distance_meters_from_previous | INTEGER | NULL, ≥ 0 | |
| travel_duration_source | VARCHAR(10) | NULL, CHECK `ck_itinerary_stops_travel_duration_source` IN (`ROUTES_API`,`ESTIMATED`,`OSRM`) from Phase 1.5 (§B10) | New values are `OSRM` or `ESTIMATED`; `ROUTES_API` is legacy, read-only, never written or relabelled. |
| unscheduled_reason | VARCHAR(30) | NULL | ITINERARY_ENGINE §4.3. |
| issues | JSON | NN, default `[]` | Stop-level issue codes. |

Constraints:
- `UNIQUE (itinerary_id, destination_id)`.
- `UNIQUE (itinerary_day_id, sequence_number)` (NULLs distinct on both engines).
- **Composite foreign key** `(itinerary_day_id, itinerary_id)` → `itinerary_days(id, itinerary_id)` ON DELETE CASCADE, backed by `UNIQUE (id, itinerary_id)` on `itinerary_days` (§B4.9). Purpose: a stop can only reference a day of **its own** itinerary. A plain foreign key on `itinerary_day_id` alone would accept a day belonging to a different itinerary — possibly another user's — and break the ownership chain user → itinerary → day → stop. The constraint replaces the plain `itinerary_day_id` foreign key. Because foreign keys with a NULL column are not checked (default `MATCH SIMPLE` on SQLite and PostgreSQL), unscheduled stops (`itinerary_day_id IS NULL`) remain valid.
- CHECK: `(status = 'SCHEDULED' AND itinerary_day_id IS NOT NULL AND sequence_number IS NOT NULL AND arrival_time IS NOT NULL AND departure_time IS NOT NULL) OR (status = 'UNSCHEDULED' AND itinerary_day_id IS NULL AND sequence_number IS NULL)`.
- A schedule save rewrites the itinerary's day and stop rows in one transaction (delete + insert), avoiding transient unique conflicts.

> **Open question (Phase 1.6).** Storing OSRM-derived durations and distances inside saved itineraries retains data derived from OpenStreetMap. Whether this forms an ODbL Derivative Database is part of DEVELOPMENT_PLAN Q-03. Legacy `ROUTES_API` values, if any exist, remain subject to Google's terms (also Q-03).
>
> If retention is not permitted, only scheduled times are kept and edits re-request every leg of affected days. Phase 1.5 writes no itinerary rows.

#### Additional CHECK constraints (implemented in Phase 1.2)

These complement the per-table constraints above. They add database-level guarantees without adding tables or columns; the ten product tables are unchanged.

| Table | Constraint name | Rule | Reason |
|---|---|---|---|
| `users` | `ck_users_email_lower_case` | `email = lower(email)` | Makes the case-insensitive uniqueness of email (§B4.1) a database guarantee rather than relying only on the service lower-casing input. |
| `users` | `ck_users_token_version_non_negative` | `token_version >= 0` | `token_version` starts at 0 and only increases (ADR-010). |
| `refresh_tokens` | `ck_refresh_tokens_expiry_after_creation` | `expires_at > created_at` | A token cannot expire before it is issued. |
| `itineraries` | `ck_itineraries_version_positive` | `version >= 1` | The optimistic-lock counter starts at 1 (FR-067). |
| `categories` | `ck_categories_code_upper_case` | `code = upper(code) AND length(code) > 0` | Portable part of the `^[A-Z][A-Z_]*$` pattern. |
| `destinations` | `ck_destinations_slug_lower_case` | `slug = lower(slug) AND length(slug) > 0` | Portable part of the `^[a-z0-9]+(-[a-z0-9]+)*$` pattern. |

The full code and slug patterns are validated by the CSV importer (§B6): regular-expression `CHECK` constraints are not portable between SQLite and PostgreSQL (ADR-004).

All constraints and indexes are named through the shared naming convention (`ck_<table>_<name>`, `uq_<table>_<columns>`, `ix_<table>_<columns>`, `fk_<table>_<first column>_<referred table>`, `pk_<table>`) so migrations behave identically on both engines. Every name must fit PostgreSQL's 63-character identifier limit; longer names are silently shortened there and would diverge from SQLite. The one convention-generated name that exceeded it (65 characters) is set explicitly as `uq_destination_opening_hours_destination_day_open` (migration `d15368893fa5`).

**ORM delete behaviour matches the database.** `ItineraryDay.stops` uses the ORM `delete` cascade with `passive_deletes`, so deleting a day through the ORM deletes its stops whether or not they are loaded — the same result as `ON DELETE CASCADE`. It has no `delete-orphan`: removing a stop from a day never deletes it, and the `status_matches_schedule` CHECK rejects a stop left `SCHEDULED` without a day.

---

#### B4.11 `rate_limit_counters` (operational)

| Column | Type | Constraints | Notes |
|---|---|---|---|
| scope | VARCHAR(40) | PK (1/3) | Rule identifier, e.g. `login_account_fail_short` (§C2.6). |
| subject_hmac | CHAR(64) | PK (2/3) | HMAC-SHA256 hex of the subject (IP, canonical email, IP + email, or refresh token) keyed with `RATE_LIMIT_HMAC_KEY`. No raw email, IP address or token is stored. |
| window_start | BIGINT | PK (3/3) | Unix seconds; windows are aligned to multiples of the rule's window length (UTC). |
| window_end | BIGINT | NN, CHECK `window_end > window_start` | Used by cleanup; independent of the current settings. |
| count | INTEGER | NN, CHECK `count >= 1` | Requests counted in the window, **saturating at limit + 1**: once a limit is exceeded the stored value stays at N + 1, however many further requests arrive. |

- The composite primary key is the counter key and the conflict target of the atomic upsert `INSERT … ON CONFLICT (scope, subject_hmac, window_start) DO UPDATE SET count = CASE WHEN count >= :cap THEN count ELSE count + 1 END RETURNING count`, with `cap = limit + 1` (SQLite ≥ 3.35, PostgreSQL).
- Index `ix_rate_limit_counters_window_end` serves cleanup (`DELETE … WHERE window_end <= now`).
- No foreign keys: counters are not tied to accounts (unknown emails are limited too) and deleting a user does not need to touch them.
- Integer Unix seconds keep window arithmetic identical on both engines.

### B5. Representing uncertain information

| Attribute | State | Planner behaviour | App display |
|---|---|---|---|
| Opening hours | `VERIFIED` + rows | Hard constraint. Recorded periods are verified; a weekday with no rows **is closed**; `closed_days_of_week` is derived. | Hours + "Verified on <date>" |
| | `UNVERIFIED` + rows | Recorded periods are **provisional**: preferred but not enforced; `HOURS_UNVERIFIED`, and `OUTSIDE_LISTED_HOURS` if scheduled outside a listed period. A weekday with no rows is **not** closed — it is treated as unknown for that day (no closure inferred, no penalty). `closed_days_of_week` is `null`. | Hours + "Not verified — confirm locally" |
| | `UNKNOWN`, no rows | Hours unknown. Neither closure nor availability is inferred; not enforced; `HOURS_UNKNOWN`. `closed_days_of_week` is `null`. | "Opening hours unknown" |
| | `ALWAYS_OPEN`, no rows | No fixed opening-hour restriction; only the daily window applies. `closed_days_of_week` is `null`. | "Open access" |
| | Known weekly closure (§B4.7a; any status except `ALWAYS_OPEN`) | **Hard constraint from `regret2-lns-1.2`:** never scheduled on that weekday, whatever the hours status; `CLOSED_ON_ALL_TRIP_DAYS` when every trip day is a known closed day. Earlier algorithms ignore it. Returned as `known_closed_days_of_week`, never merged into `closed_days_of_week`, and never makes the hours `VERIFIED`. Weekdays without a known closure keep the meaning of their status: an `UNVERIFIED` weekday without rows, or any weekday of an `UNKNOWN` destination, stays unknown, not closed. | A separate line, for example "Closed on Mondays (published by source)"; under `UNVERIFIED` the day line reads "Monday: Closed (published by source)"; `UNKNOWN` keeps "Opening hours unknown" with the closure line below it |
| Visit duration | value / NULL | Value × pace factor / category default + `VISIT_DURATION_DEFAULTED`. | "About N min" / "(typical for category)" |
| Entry fee | `FREE` / `PAID` + amounts / `VARIES` / `UNKNOWN` | Not used. | Amounts or status; never "₹0" for unknown. `PAID` means a permitted source confirms an entry charge exists; an amount column is filled only when the source states the visitor class (Indian/domestic or foreign). A published adult fee without a nationality distinction leaves both columns empty and is stated in `notes` with its ambiguity; child, camera and other fees appear in `notes` with their source. `PAID` also applies when a charge exists but its amount is unknown (both amount columns empty). `VARIES` only when the adult admission amount itself legitimately changes according to a documented condition or schedule (for example weekday and weekend rates); both adult amount columns stay empty and the documented variation is explained in `notes`. Child-versus-adult or domestic-versus-foreign pricing alone, unknown amounts, conflicting sources and undocumented fee differences are not `VARIES` (curation guide §8.1.1). `FREE` only when a source explicitly confirms free entry; `UNKNOWN` when no statement is found; `0` is never entered for an unknown amount. |
| Image | NULL | — | Category placeholder graphic. |
| Verification date | NULL | — | "Not yet verified" |
| Travel time | `OSRM` / `ESTIMATED`; legacy `ROUTES_API` (stored itineraries only, §B10) | All stored values are used; `ESTIMATED` adds `TRAVEL_TIME_ESTIMATED`. | "Est." badge for `ESTIMATED`; OpenStreetMap credit where `OSRM` values are shown (NFR-024); display of legacy `ROUTES_API` decided in Phase 1.6 (DEVELOPMENT_PLAN Q-20). |

`last_verified_on` applies to the whole record (DEVELOPMENT_PLAN A-11). It is set only when a review of the whole record has verified every essential field (identity, district and categories, the access coordinate and its provenance, opening hours and fee status), and it records the date that review was completed. Dates for individual fields are kept in the curation evidence log, not in the catalogue; a record whose fields are only partly confirmed keeps `last_verified_on` empty, and therefore its hours stay `UNVERIFIED`. Provenance is per destination (`source_name`, `source_url`, `source_retrieved_on`, `last_verified_on`) plus the per-attribute statuses `opening_hours_status` and `entry_fee_status`; there is no per-field provenance table.

**Known limitation — seasonal closures.** Seasonal, festival, public-holiday and weather closures (for example monsoon or breeding-season closures of parks and waterfalls) are not modelled; they appear only in `notes`, and the planner cannot avoid them (ITINERARY_ENGINE L-04). Known weekly closures (§B4.7a) cover only a closure that repeats on the same weekday every week. Public holidays (including the national holidays some sources list beside a weekly closing day) and occasional, temporary or unannounced closures are still not modelled. The details screen shows `notes` and a "confirm locally before visiting" line.

**Fee published without a nationality distinction.** For `PAID` with both `domestic_adult_inr` and `foreign_adult_inr` empty, the Android details screen shows a single line, "Entry fee charged. Amounts by visitor type not confirmed." (string resource `fee_paid_amounts_not_listed`, in `DestinationDetailActivity.fee()`), instead of two "amount not known" lines. The published fee, with its ambiguity, stays in `notes`, and the "Notes" section is shown whenever notes are present. The app never infers a nationality-specific rate from an undifferentiated fee and never displays an invented amount. All other combinations are unchanged: `PAID` with one or both amounts shows "Indian adult: …" and "Foreign adult: …" lines, with "amount not known" for a missing one; `FREE`, `VARIES` and `UNKNOWN` show their status lines. Child, camera and other fees continue to appear only through "Notes". The change is Android-only: no backend, API, schema or fee-status change.

Implementation-time validation (2026-12-04): 141 Android unit tests and 52 instrumented tests passed on the emulator, including 11 regression tests in `DestinationFeeDisplayInstrumentedTest`; debug and release builds passed. Representative cases were checked in the light and dark themes using synthetic test data. Real curated catalogue data has not yet been tested, because the production destination catalogue is not yet populated. Android lint reports no findings in the changed files, but the project is not lint-clean: an existing error in the machine-specific `local.properties` (`PropertyEscape`) remains unresolved and is outside this change.

---

### B6. Validation rules

| Rule | Where |
|---|---|
| Email syntax, ≤ 254 chars, stored lower-case | API |
| Password 10–128 characters, not equal to email | API |
| Display name 1–60 chars, no control characters | API |
| Times strictly `HH:MM` 24-hour; window 120–960 minutes | API |
| Coordinates finite numbers inside the approximate Kerala bounding box: latitude 8.0–13.0, longitude 74.5–77.6 (sanity check, not a boundary test) | Importer, API |
| `slug` unique in file; `district` is a valid code; every category code exists; primary category listed among categories | Importer |
| Hours rows only for `VERIFIED`/`UNVERIFIED`; none for `UNKNOWN`/`ALWAYS_OPEN`; intervals non-overlapping; `open < close` | Importer |
| `VERIFIED` hours require `last_verified_on`; date not in the future | Importer |
| Known closures (§B8.2): slug in `destinations.csv`; `day_of_week` 1–7; at most one row per destination and weekday (`DUPLICATE_CLOSURE_DAY`); 1–10 evidence IDs (`EV-` + digits, ≤ 200 characters), each meeting the evidence requirements; no closure on a weekday with opening-hours rows (`KNOWN_CLOSURE_HOURS_CONFLICT`) or for `ALWAYS_OPEN` (`KNOWN_CLOSURE_STATUS_CONFLICT`) | Importer. The weekday range, non-empty evidence and one row per weekday are also database constraints (§B4.7a) |
| `source_url`, `website_url`, `image_source_url` are `https://` URLs with a host, no credentials, no whitespace, ≤ 500 chars | Importer |
| `image_ref` is a relative path into application-controlled image storage: lower-case segments of `a-z`, `0-9`, `_`, `-` separated by `/`, ending in `.jpg`, `.jpeg`, `.png` or `.webp`; no scheme, host, leading `/`, `.`/`..` segment, empty segment, backslash, `%`-escape, query or fragment; ≤ 500 chars. A URL is rejected (`IMAGE_REF_NOT_RELATIVE`). The API re-checks the stored value before building `image_url` and returns no image for an unsafe one (rows written outside the importer) | Importer, API |
| Google rejection: `source_url` and `image_source_url` must not point to a Google host (`google.<tld>` and subdomains, `goo.gl`, `g.co`, `googleusercontent.com`, `ggpht.com`, `gstatic.com`, `googleapis.com`); `source_name` must not name Google or Google Maps. **Errors, not warnings** (§B8.6) | Importer |
| `source_retrieved_on` required when a destination is created; not in the future | Importer |
| The reserved token `__CLEAR__` is never accepted as content (§B8.3) | Importer |
| `fold(name)` must not be empty (a name made only of punctuation is rejected) and at most 300 characters (`NAME_KEY_TOO_LONG`, §B7.1) | Importer |
| Itinerary: 1–14 days; 1–20 unique active destinations; overrides within date range | API |

---

### B7. Indexing

| Index | Purpose |
|---|---|
| `users(email)` unique | Login |
| `refresh_tokens(token_hash)` unique; `(family_id)`; `(user_id)` | Refresh, reuse detection, revoke-all |
| `destinations(slug)` unique | Import upsert |
| `destinations(is_active, district)` | List and filter |
| `destinations(is_active, name_key, id)` | *Phase 1.4.* Default `name` sort with stable pagination |
| `destination_categories(category_id, destination_id)` | Category filter |
| `destination_opening_hours(destination_id, day_of_week)` | Details and planner. **Provided by** the unique constraint `uq_destination_opening_hours_destination_day_open` on `(destination_id, day_of_week, open_time)`; no separate index is created (see note below). |
| `destination_known_closures(destination_id, day_of_week)` | *Planner 1.2.* Details and planner. **Provided by** the unique constraint `uq_destination_known_closures_destination_day`; no separate index. |
| `itineraries(user_id, created_at)` | Itinerary list |
| `itinerary_days(itinerary_id, day_number)` unique; `(id, itinerary_id)` unique | Day lookup; target of the stops' composite foreign key (§B4.10) |
| `itinerary_stops(itinerary_id, destination_id)` unique; `(itinerary_day_id, sequence_number)` unique | |
| `rate_limit_counters(scope, subject_hmac, window_start)` primary key; `(window_end)` | Atomic counter upsert; expired-window cleanup |

**Covered index.** Both SQLite and PostgreSQL implement a unique constraint with a B-tree index. A B-tree index on `(destination_id, day_of_week, open_time)` also serves lookups on any leading prefix of its columns — `(destination_id)` and `(destination_id, day_of_week)` — so a separate `(destination_id, day_of_week)` index would duplicate it, costing extra storage and extra work on every insert, update and delete without speeding up any query. **Foreign-key lookups.** Neither SQLite nor PostgreSQL indexes foreign-key columns automatically, so every child-side lookup (run on parent `DELETE`) was checked with `EXPLAIN QUERY PLAN`:

- All nine `ON DELETE CASCADE` foreign keys (eight before Planner 1.2, plus `destination_known_closures.destination_id`) use an index, through the unique constraints and indexes above. The composite ownership key `itinerary_stops(itinerary_day_id, itinerary_id)` is served by the leading column of `(itinerary_id, destination_id)` or `(itinerary_day_id, sequence_number)`; either bounds the search to one itinerary's stops (≤ 20), so a dedicated index is unnecessary.
- Three `ON DELETE RESTRICT` foreign keys are deliberately **not** indexed: `destinations.primary_category_id`, `itinerary_stops.destination_id` and `user_preferred_categories.category_id`. Their parents (categories, destinations) are catalogue rows that are never deleted in normal operation — destinations are deactivated (§B1) — so the lookup runs only on a rare maintenance delete. An index on `itinerary_stops.destination_id` would add write cost to the largest table, which is rewritten on every schedule save.
- Required for correctness (not performance): a unique index on every referenced parent key — primary keys, and `UNIQUE (id, itinerary_id)` on `itinerary_days` for the composite key.

These expectations are enforced by tests (`tests/test_migrations.py`).

#### B7.1 Text folding and search (Phase 1.4)

`lower()`/`LIKE` cannot be used directly: SQLite folds only ASCII case (`lower('ÉDAKKAL')` returns `'Édakkal'`; `'Édakkal' LIKE '%édakkal%'` is false), while PostgreSQL `ILIKE` folds Unicode, so results would differ between development and production. Neither ignores diacritics (`kovalam` ≠ `Kōvalam`). Search therefore runs on a precomputed folded column, giving identical results on both engines.

`fold(s)` — the exact algorithm, steps in this order:

1. **NFKD** (`unicodedata.normalize("NFKD", s)`): separates accents from letters (`ō` → `o` + U+0304) and expands compatibility characters (`ﬃ` → `ffi`, `Ⅻ` → `XII`, `①` → `1`).
2. **Remove Latin accent marks only:** delete every code point in U+0300–036F, U+1AB0–1AFF, U+1DC0–1DFF, U+20D0–20FF and U+FE20–FE2F. No other mark is removed — Malayalam vowel signs, the virama U+0D4D and other non-Latin combining characters are kept (removing every mark would turn `ബീച്ച്` into `ബീചച`).
3. **Unicode case folding** (`str.casefold()`, never `lower()`): `ß` and `ẞ` → `ss`; `İ` → `i` (its dot was removed in step 2).
4. **Separators:** replace each maximal run of code points whose general category does not start with `L`, `N` or `M` (punctuation, symbols, spaces including no-break space, separators, controls) with one U+0020 space; strip leading and trailing spaces.
5. **NFC** (`unicodedata.normalize("NFC", …)`): recomposes, e.g. the Malayalam two-part vowel sign U+0D46 + U+0D3E → U+0D4A, so stored keys and folded queries compare equal.

Reference definition (the application module and the migration's frozen copy must match it exactly):

```python
LATIN_MARK_RANGES = ((0x0300, 0x036F), (0x1AB0, 0x1AFF), (0x1DC0, 0x1DFF), (0x20D0, 0x20FF), (0xFE20, 0xFE2F))

def fold(s: str) -> str:
    s = unicodedata.normalize("NFKD", s)
    s = "".join(c for c in s if not any(lo <= ord(c) <= hi for lo, hi in LATIN_MARK_RANGES))
    s = s.casefold()
    out, in_gap = [], False
    for c in s:
        if unicodedata.category(c)[0] in "LNM":
            out.append(c)
            in_gap = False
        elif not in_gap:
            out.append(" ")
            in_gap = True
    return unicodedata.normalize("NFC", "".join(out).strip(" "))
```

Examples: `Kōvalam Beach` (composed or decomposed `ō`) → `kovalam beach`; `Straße`, `STRASSE` → `strasse`; `Fort Kochi (Fort Cochin)` → `fort kochi fort cochin`; `  Munnar — Top Station ` (with tab and no-break space) → `munnar top station`; `ബീച്ച്` and `കൊച്ചി` are unchanged.

Properties, checked over every assigned code point of Unicode 15.1 (Python 3.13): no Latin accent mark survives; `fold(fold(s)) == fold(s)`; composed and decomposed input fold identically.

**One behaviour, two copies.** The application has one `fold`, used by the importer and by query parsing. The Phase 1.4 migration holds a frozen copy (copied, not imported), so later application changes cannot alter that historical migration. A parity test runs both over the shared fixtures and over every assigned code point and requires identical output. If the application `fold` ever changes, the importer's refresh (§B8.7 step 9) rewrites stored keys; the old migration is not edited.

**Unicode version.** Results depend on Python's Unicode tables (`unicodedata.unidata_version`, `15.1.0` on Python 3.13), which a frozen code copy cannot freeze. A test pins the version, so a Python upgrade fails it deliberately; after review the pin is updated and the importer is run, which recomputes every stored key.

**Length.** Folding can lengthen text. Measured over all of Unicode 15.1, one code point expands to at most 18 characters / 33 UTF-8 bytes (U+FDFA, an Arabic ligature); a code point without a compatibility decomposition expands to at most 2 (`ß` → `ss`). Therefore:
- `name_key` and `search_text` are `TEXT`, so no value is truncated or rejected for length on either engine — including rows backfilled by the migration (a 150-character name of U+FDFA folds to 2,700 characters).
- The importer rejects a name whose fold exceeds 300 characters (`NAME_KEY_TOO_LONG`). Every 150-character name without compatibility characters folds to ≤ 300, so only ligature-padded names are affected. This keeps every importer-written key ≤ 1,200 UTF-8 bytes, below PostgreSQL's B-tree entry limit (≈ 2,700 bytes) for the `(is_active, name_key, id)` index.
- SQLite has no index-entry limit, so the migration cannot fail on length there. A PostgreSQL database is migrated empty and filled only by the importer (§A9), so its keys stay ≤ 1,200 bytes.

**Required tests:** composed vs decomposed accents; `ß`, `ẞ`, `İ`; Malayalam vowel signs (including two-part signs), virama and chillu letters; punctuation, symbols, tabs, no-break and repeated spaces; leading/trailing separators; empty results; idempotence; the parity test; the Unicode-version pin; and length — 150-character names folding to exactly 300 characters (accepted, stored and read back in full), to 301 (rejected) and a 150-character U+FDFA name backfilled by the migration and stored in full.

- `name_key = fold(name)`.
- `search_text = fold(name) + " " + fold(short_description) + " " + fold(location_text) + " " + fold(description)` (NULL parts omitted).
- Query: `q` is folded the same way and split on spaces into terms; each term becomes `search_text LIKE :term ESCAPE '\'`, with `%`, `_` and `\` escaped and the value bound as a parameter; terms are combined with `AND`.
- A leading-wildcard `LIKE` scans the active rows; this is adequate for ≤ ~1,000 rows on both engines (DEVELOPMENT_PLAN A-03). Above ~10,000 rows, add a PostgreSQL-only `pg_trgm` GIN index in its own migration. Full-text engines (SQLite FTS5, PostgreSQL `tsvector`, Elasticsearch) are not used.

---

### B8. CSV source files and import

Three files in `data/` (Phase 2; delivered as "Phase 1.4"), plus, since Planner 1.2, the optional `data/destination_known_closures.csv` (§B8.2). `data/` is the repository-root folder (`--data-dir ..\data` when the command runs from `backend/`). The importer reads only these named files. When the closures file cites evidence, it also reads `data/curation/evidence_log.csv`, read-only and only to check that each cited evidence ID exists and qualifies (§B8.2). Every other file under `data/` — the curation guide `data/CURATION_GUIDE.md` and the other records in `data/curation/` — is never read and cannot affect an import. The evidence log cannot approve, suppress or change anything else in an import. Category links stay a column of `destinations.csv` (at most five codes, so a separate link file would only add cross-file errors); opening hours have their own file because the number of rows per destination varies.

**The importer is an upsert/patch mechanism, not a declarative snapshot.** The files state values to create or change; after an import the database is the previous database plus those changes. Values the database holds but the files do not state are kept — empty optional cells, hours of destinations with no rows in the hours file, destinations and categories absent from the files — and are listed in the database-only report (§B8.3). Removal is always explicit: `__CLEAR__`, `is_active = false`, `--deactivate-missing`, or (for hours) a status change to `UNKNOWN` or `ALWAYS_OPEN`.

#### B8.1 File format

- UTF-8; a leading byte-order mark is accepted and stripped; invalid UTF-8 is an error naming the row.
- Comma-separated, one header row, RFC 4180 quoting. Quoted newlines are allowed only in `description` and `notes`.
- The header must contain exactly the expected column names (order free). Unknown or missing columns are errors (this also rejects an `id` column).
- Limits: 5 MB and 5,000 data rows per file.
- Every cell is trimmed and normalised to NFC. Control characters are rejected (except newlines in `description`/`notes`), as are zero-width and bidirectional formatting characters. Malayalam and other non-Latin scripts are allowed in text columns; slugs and codes are ASCII.
- **Legacy Malayalam chillus are canonicalised; every other ZWJ/ZWNJ (U+200D/U+200C) is rejected.** Before Unicode 5.1 a chillu letter was written as consonant + virama (U+0D4D) + ZWJ. After NFC and before the invisible-character check, every cell of every import file has exactly these six sequences rewritten to the atomic chillu letters:

  | Legacy sequence | Atomic chillu |
  |---|---|
  | U+0D23 ണ + U+0D4D + U+200D | U+0D7A ൺ |
  | U+0D28 ന + U+0D4D + U+200D | U+0D7B ൻ |
  | U+0D30 ര + U+0D4D + U+200D | U+0D7C ർ |
  | U+0D32 ല + U+0D4D + U+200D | U+0D7D ൽ |
  | U+0D33 ള + U+0D4D + U+200D | U+0D7E ൾ |
  | U+0D15 ക + U+0D4D + U+200D | U+0D7F ൿ |

  Nothing else changes, and atomic input is unaffected (the rewrite is idempotent). Each rewritten cell is reported as an info issue `LEGACY_CHILLU_CANONICALISED` (file, row, column), which never blocks an import, even with `--strict`. The stored text therefore differs from the CSV bytes only by these substitutions. Any ZWJ/ZWNJ left after the rewrite is rejected as `FORBIDDEN_CHARACTER`. This covers ZWNJ, ZWJ after any other consonant, ZWJ without a preceding virama, ZWJ before a virama, and a stray joiner after a legacy chillu. The error message names the accepted sequences.

  Reason: the atomic chillus have no decomposition mapping, so NFC/NFKC never unify the two spellings, and `fold()` treats ZWJ/ZWNJ (category Cf) as separators. Passing joiners through would give one word two different `name_key`s, so duplicate detection would miss it, a search for `മൂന്നാർ` would not find `മൂന്നാര്‍`, and a word-internal joiner would split one word into two search terms. After canonicalisation, legacy and atomic input store identical text, `name_key` and `search_text`. Duplicate detection and search therefore behave identically for both. Tests pin all six sequences, the round trip and the rejections.

  `fold()` and the frozen migration copy are unchanged. No joiner ever reaches either of them, so the migration is unaffected.

  Limitation: the API `q` parameter is not canonicalised. A query typed in the legacy form is folded with the joiner as a separator and does not match atomic text. Current keyboards produce atomic chillus. Supporting ZWNJ itself would need a `fold()` change and is out of scope.
- Types are strict: integers without a decimal part; coordinates parsed as decimals with at most 6 decimal places; booleans `true`/`false`; dates `YYYY-MM-DD`; times `HH:MM` (IST, `00:00`–`23:59`).

#### B8.2 Columns

`data/categories.csv` — `code,name,default_visit_minutes,display_order`. Every column is required on every row: `code` matches `^[A-Z][A-Z_]*$`, ≤ 30, unique; `name` ≤ 50; `default_visit_minutes` 15–480; `display_order` integer ≥ 0, unique.

`data/destinations.csv`:

```
slug,name,district,category_codes,latitude,longitude,location_text,short_description,description,typical_visit_minutes,opening_hours_status,entry_fee_status,entry_fee_domestic_adult_inr,entry_fee_foreign_adult_inr,notes,website_url,image_ref,image_attribution,image_licence,image_alt_text,image_source_url,source_name,source_url,source_retrieved_on,last_verified_on,is_active
```

| Column | Class (§B8.3) | Rules |
|---|---|---|
| `slug` | Required | `^[a-z0-9]+(-[a-z0-9]+)*$`, ≤ 100, unique in the file; the import identity |
| `name` | Required | ≤ 150; `fold(name)` 1–300 characters (§B7.1) |
| `district` | Required | One of the 14 codes, exact upper case |
| `category_codes` | Required | 1–5 distinct codes separated by `\|`, each present in `categories.csv`; the **first** is the primary category |
| `latitude`, `longitude` | Required | Kerala bounding box: 8.0–13.0, 74.5–77.6 |
| `location_text` | Optional | ≤ 200 |
| `short_description` | Required | ≤ 300 |
| `description` | Optional | ≤ 5,000 |
| `typical_visit_minutes` | Optional | 10–600 |
| `opening_hours_status` | Required | `VERIFIED`, `UNVERIFIED`, `UNKNOWN`, `ALWAYS_OPEN` |
| `entry_fee_status` | Required | `FREE`, `PAID`, `VARIES`, `UNKNOWN` |
| `entry_fee_domestic_adult_inr`, `entry_fee_foreign_adult_inr` | Optional | Integer ≥ 0; allowed only when the effective status is `PAID` |
| `notes` | Optional | ≤ 2,000 |
| `website_url` | Optional | URL rules (§B6) |
| `image_ref`, `image_attribution`, `image_licence`, `image_alt_text`, `image_source_url` | Optional **group** | All five together (§B8.3); attribution ≤ 300; licence one of `CC0`, `PUBLIC_DOMAIN`, `CC-BY-4.0`, `CC-BY-SA-4.0`, `OWN`; alt text ≤ 200; `image_ref` a relative path (§B6); `image_source_url` not a Google host |
| `source_name` | Required | ≤ 200; must not name Google or Google Maps |
| `source_url` | Optional | URL rules; no Google host |
| `source_retrieved_on` | Required on create | Date, not in the future |
| `last_verified_on` | Optional | Date, not in the future; required when the effective hours status is `VERIFIED` |
| `is_active` | Defaulted | `true`/`false`; empty on create = `true` |

`data/destination_opening_hours.csv` — `destination_slug,day_of_week,open_time,close_time`, all required: the slug must appear in `destinations.csv`; `day_of_week` 1–7 (Monday = 1); `open_time < close_time` (no period crosses midnight); periods on the same day may not overlap or touch; at most 4 periods per day; duplicate rows are errors.

`data/destination_known_closures.csv` (optional; *Planner 1.2*) — `destination_slug,day_of_week,evidence_ids`, all required. When the file is absent, every stored closure is kept.
- `destination_slug` must appear in `destinations.csv` (`CLOSURE_UNKNOWN_SLUG`).
- `day_of_week` is 1–7 (Monday = 1). A destination may have at most one row per weekday (`DUPLICATE_CLOSURE_DAY`). The reserved token `__CLEAR__` in `day_of_week` removes all the destination's stored closures. It requires an empty `evidence_ids` (`CLEAR_WITH_EVIDENCE`) and must be the destination's only row (`CLEAR_WITH_CLOSURES`).
- `evidence_ids` holds 1–10 pipe-separated IDs, each `EV-` followed by at least four digits, ≤ 200 characters in total (`EVIDENCE_REQUIRED`, `INVALID_EVIDENCE_ID`, `INVALID_EVIDENCE_IDS`, `TOO_LONG`).
- **Evidence requirements.** Each cited ID must be in `data/curation/evidence_log.csv` (`EVIDENCE_NOT_FOUND`). If the log is absent the import fails with `EVIDENCE_LOG_MISSING`; if it lacks one of the columns read (`evidence_id`, `destination_slug`, `field_name`, `evidence_role`, `source_type`), with `MISSING_COLUMN`. An ID recorded more than once in the log produces the warning `EVIDENCE_ID_DUPLICATED`, and citing it is rejected as not found. The cited row must:
  - belong to the same destination (`EVIDENCE_OTHER_DESTINATION`);
  - record the `closures` or `opening_hours` field (`EVIDENCE_WRONG_FIELD`);
  - be an external source: role `PRIMARY`, `CROSS_CHECK` or `CONFLICT`, and a `source_type` other than `CURATOR_ASSESSMENT` (`EVIDENCE_NOT_EXTERNAL`). Lead, comparison, derived and assessment rows do not qualify. A `CONFLICT` row is a source that disagrees on some detail, such as the times, and may still state the closing day.

  At least one cited ID must be `PRIMARY` (`EVIDENCE_PRIMARY_REQUIRED`). The importer checks only these columns; whether each cited source really states the closure is a curation check (curation guide §7.3).
- **Cross-file rules, on the effective record.** No known closure for an effective `ALWAYS_OPEN` status (`KNOWN_CLOSURE_STATUS_CONFLICT`). No known closure on a weekday that will have opening-hours rows after the import, whether those rows come from the hours file or are already stored (`KNOWN_CLOSURE_HOURS_CONFLICT`). Every other status may have known closures, including `UNKNOWN` (no periods) and `UNVERIFIED`. The status itself is never changed.

#### B8.3 Empty cells and `__CLEAR__`

An empty cell never erases stored data. Clearing requires the reserved token `__CLEAR__`.

| Column class | New destination | Existing destination |
|---|---|---|
| **Required** | Empty → error | Empty → error. Populated → value replaced. |
| **Optional** | Empty → `NULL`, never an empty string. `__CLEAR__` → `NULL` (so the same file can also build a fresh database). | Empty → **existing value preserved**. Populated → value replaced. `__CLEAR__` → value set to `NULL`. |
| **Required on create** (`source_retrieved_on`) | Empty → error | Empty → preserved (warning if still `NULL`). `__CLEAR__` → error. |
| **Defaulted** (`is_active`) | Empty → `true` | Empty → preserved. `__CLEAR__` → error. |

Rules:
- **Empty means absent.** A cell that is empty after trimming is never stored as `''`: on a new destination every empty nullable optional column is `NULL`, and on an existing one the stored value is kept. Required columns are validated (present, typed, in range) on every row, new or existing. A test asserts that no optional text column holds `''` after any import.
- `__CLEAR__` is recognised only as the **entire** cell (case-sensitive, after trimming) in a clearable column. Anywhere else — in a required column, in `categories.csv` or the hours file, or inside other text — and in any letter case, it is rejected with `RESERVED_TOKEN`. It can therefore never be stored as destination content.
- **Image group** (`image_ref`, `image_attribution`, `image_licence`, `image_alt_text`, `image_source_url`) is atomic, so an attribution can never be preserved alongside a different image: all five cells empty → group preserved; all five populated → group replaced; `image_ref = __CLEAR__` with the other four empty or `__CLEAR__` → all five cleared. Any other combination → `IMAGE_GROUP_INCOMPLETE`.
- **Validation runs on the effective record** (stored values merged with the row). Examples: changing `entry_fee_status` from `PAID` to `FREE` while stored amounts exist requires `__CLEAR__` in both amount cells, otherwise `FEE_AMOUNTS_REQUIRE_CLEAR`; clearing `last_verified_on` while the effective status is `VERIFIED` is an error.
- **Category links:** `category_codes` is required, so each row states the full set, which replaces the stored set when it differs.
- **Opening hours:** a destination with one or more rows in the hours file has its full set replaced by those rows. A destination with no rows in the file keeps its stored rows. If the effective status is `UNKNOWN` or `ALWAYS_OPEN`, any row for that destination in the hours file is an error (`HOURS_NOT_ALLOWED_FOR_STATUS`), and all its stored rows are removed — the status change is the explicit instruction, so no `__CLEAR__` is needed. The dry-run and the report list every removed row (slug, day, open, close) with its reason — `status changed to UNKNOWN/ALWAYS_OPEN` or `replaced by destination_opening_hours.csv` (the stored set differs from the rows in the file) — and the summary and JSON report count the two separately (`opening_hours_rows_removed_by_status_change`, `opening_hours_rows_replaced_by_hours_file`; `opening_hours_removal_reason` per destination). An effective `VERIFIED` status with no rows (closed every day) or `UNVERIFIED` with no rows produces a warning.
- **Known closures** (*Planner 1.2*) follow the same patch rule as opening hours but are independent of the hours status. A destination with one or more rows in `destination_known_closures.csv` has its full stored set replaced by those rows; a changed evidence list for the same weekday is a replacement. A destination with no rows keeps its stored closures (info `KNOWN_CLOSURES_PRESERVED`). A `__CLEAR__` row removes them all. A status change never removes closures; a change to `ALWAYS_OPEN` while closures exist is an error, so they must be cleared first. The plan lists each change as `ADD KNOWN CLOSURE <slug> day <d> (<ids>)` or `REMOVE KNOWN CLOSURE <slug> day <d> (<ids>)`. The summary counts `known_closures_added` and `known_closures_removed`, and the JSON report lists the added and removed closures per destination. A destination whose only change is its closures is counted as updated, and its `updated_at` changes.
- **Database-only report:** because the import is a patch, the dry-run (and every run) lists what the database holds that the files do not state: (a) per existing destination, each field empty in the CSV but non-NULL in the database, with its stored value (shortened); (b) destinations with stored hours and no rows in the hours file; (c) destinations missing from `destinations.csv` (`MISSING_FROM_CSV`, §B8.4); (d) categories missing from `categories.csv`. (a) and (b) are information, (c) and (d) warnings. This lets the curator keep the files a complete record; a fresh database built from the same files would hold nothing in those places.

#### B8.4 Missing destinations and deactivation

- A slug in the database but absent from `destinations.csv` produces a `MISSING_FROM_CSV` warning and is left **unchanged**.
- `--deactivate-missing` sets `is_active = false` for those slugs, and lists each one. It is never the default.
- **`--strict` and `--deactivate-missing` cannot be usefully combined** under the current warning policy: every missing slug is a `MISSING_FROM_CSV` warning and `--strict` rejects on any warning, so `--strict` rejects exactly the imports `--deactivate-missing` would act on (nothing is written). Run deactivation imports without `--strict`, after reviewing the dry-run.
- For the same reason, `--strict` cannot pass on a catalogue that contains a reviewed nearby pair (§B8.5): the `NEARBY_DESTINATIONS` warning recurs on every import. Such imports are accepted on a reviewed `--dry-run` without `--strict`; the warning is kept, not suppressed, and `--strict` keeps rejecting every warning.
- `is_active = false` in a row also deactivates. Reactivation requires an explicit `is_active = true`. An inactive destination present in the CSV with an empty `is_active` stays inactive and produces a warning.
- The importer never physically deletes a destination, category, category link (except by replacing the stated set) or anything an itinerary references. Inactive is not deleted: inactive destinations remain readable through `GET /destinations/{id}` and inside itineraries.
- Categories absent from `categories.csv` are kept unchanged (warning). Every code referenced by `destinations.csv` must be in `categories.csv`.

#### B8.5 Duplicate detection

Nothing is merged automatically.

| Check | Result |
|---|---|
| Same `slug` twice in a file (both rows reported) | Error |
| Same `code` or `display_order` twice in `categories.csv` | Error |
| An `id` column | Error (unknown column; database IDs are never imported) |
| Same `name_key` in the same district (file or database) | Warning |
| Name similarity ≥ 0.85 (`difflib.SequenceMatcher` on `name_key`) in the same district | Warning naming both slugs |
| Two destinations < 200 m apart (haversine), any district — catches slug renames, which appear as a new slug plus a missing one | Warning naming both slugs |

Comparisons cover file rows and database rows absent from the file. At ≤ 5,000 rows the pairwise checks are cheap.

**Reviewed nearby pairs.** `NEARBY_DESTINATIONS`, `DUPLICATE_NAME` and `SIMILAR_NAME` are prompts for review and are never suppressed in code or data. A duplicate (same attraction, renamed slug, a sub-feature recorded twice) is corrected in the data. Two distinct attractions are kept only with an owner-approved entry in the reviewed-warnings register `data/curation/reviewed_warnings.csv` (not read by the importer): warning code, both slugs, reported distance, why they are distinct, supporting evidence, outstanding uncertainties and owner approval date. The entry does not resolve the warning, which appears in every report while both records exist; it records that the owner reviewed and accepted it. Because the warning recurs, `--strict` cannot pass on such a catalogue (§B8.4). An import is accepted on a non-strict `--dry-run` with zero errors in which every pair warning matches an approved register entry (same code and slug pair, reported distance within 25 m) and every other warning is corrected or individually approved by the owner; the review, file checksums and owner approval are recorded in `data/curation/import_review_log.csv`, and the import that follows uses byte-identical files.

*Pilot example:* Mattancherry Palace and Paradesi Synagogue in Kochi are about 117 m apart and are distinct attractions (separate identities; a palace museum and an active synagogue; different opening regimes; separate entrances not yet confirmed). Both are to be kept with an owner-approved register entry, and their `NEARBY_DESTINATIONS` warning stays visible. Neither has been imported, and neither is ready for import. *Update (owner decisions, 5 December 2026):* Mattancherry Palace is on Hold and deferred from the prototype catalogue because of its known coordinate-provenance issue, so this pair is not expected in the first import; if Mattancherry returns, the procedure above applies unchanged. The proposal to replace register entries with a one-line note in the import review log (PROJECT_SCOPE_REASSESSMENT REC-07) was **rejected**: the register and the acceptance rule above stay in force. The prototype catalogue does not deliberately include nearby attractions merely to exercise this warning (DEVELOPMENT_PLAN Q-01).

#### B8.6 Licensing and provenance gate

- The Google Maps licensing check (DEVELOPMENT_PLAN Q-19) is recorded: no Google Maps content is stored, and Google Maps is not consulted during curation. Real data is imported only from files prepared under the curation guide (`data/CURATION_GUIDE.md`) and after a reviewed `--dry-run` (§B8.5); tests and examples keep using synthetic data.
- The 2022 dataset, collected with Google and Google Maps, is **not** a source of truth. At most it is a checklist of place names to research independently.
- No Google Maps content — coordinates, opening hours, descriptions, photos, reviews or ratings — enters the permanent catalogue, whether fetched through an API or copied by hand from Google Maps pages.
- Google Maps is not a verification or visual cross-check source: no coordinate or other value is accepted, rejected or adjusted by reference to Google Maps.
- Google URLs as provenance (`source_url`, `image_source_url`) and a `source_name` naming Google are **rejected** (errors). `image_ref` cannot reference any external host (§B6), so no image is displayed from Google or any other third-party host; image files enter application-controlled storage only from permitted, licensed sources.
- The importer does not check `website_url` or `notes` for Google links or content; the curation review does. No Google link is entered in any field.
- Use independently sourced information from permitted sources: official sites (Kerala Tourism, District Tourism Promotion Councils, ASI, Kerala Forest Department, official site of the place) for facts; coordinates: for the production-quality standard, only with traced, permitted provenance — the curator's own field reading, an official dataset whose licence permits reuse, or a Wikidata (CC0) statement whose references trace to such a source (Wikidata's licence alone is not enough; DEVELOPMENT_PLAN Q-02); for the prototype catalogue (Q-02 as amended 5 December 2026), also a Wikidata P625 (CC0) value whose underlying source cannot be traced, with its QID, available references (or "none") and access date recorded, its limitations documented and its plausibility assessed — never a value whose references show a known prohibited or unacceptable origin (Google Maps, ISRO Bhuvan), and such a value is not thereby verified; OpenStreetMap for comparison only — no OSM value, and no Wikidata value whose references show an OSM import, is copied into the catalogue unless DEVELOPMENT_PLAN Q-22 allows it; the curator's own verification. Descriptions are written by curators, never copied.
- Images must be the curator's own or openly licensed (allow-list in §B8.2), with attribution, licence and source page.
- These rules are engineering safeguards, not legal advice; terms change and are re-checked before use.

#### B8.7 Command, procedure and report

```
python -m app.cli.import_catalogue --data-dir ..\data [--dry-run] [--strict] [--deactivate-missing] [--report PATH]
```

Run from `backend/`; `--data-dir` is resolved against the current directory, so `..\data` is the repository-root `data/`.

1. Read all three files completely, and `destination_known_closures.csv` when present; compute and print each file's SHA-256. When the closures file cites evidence, also read `curation/evidence_log.csv` (read-only; its checksum is not printed).
2. Validate every row (§B8.1–§B8.3, §B6).
3. Validate across files (category codes, hour slugs, closure slugs and weekdays, closure evidence).
4. Load the stored categories, destinations, links and hours.
5. Build effective records (§B8.3) and validate them.
6. Run duplicate analysis (§B8.5).
7. **If there are errors** (or warnings with `--strict`): print the report, exit `1`, write nothing.
8. Build the change plan: for each slug, created, updated (each field old → new), cleared fields, unchanged; link and hour diffs, including every opening-hours row to be removed; the database-only report (§B8.3); missing slugs; deactivations.
9. Apply the plan in **one transaction**: categories upserted by `code`, destinations by `slug`, `name_key` and `search_text` are recomputed for **every** destination in the database (including those absent from the files) and written where they differ, so stored keys always match the application's `fold`; these refreshes are reported separately (`DERIVED_REFRESHED`) and do not change `updated_at`. `updated_at` changes only when a curated value changes. `--dry-run` applies the plan (exercising database constraints) and then rolls back. Any database error rolls back and exits `2`.
10. Print the summary: checksums; categories inserted/updated; destinations inserted/updated/unchanged/deactivated; fields cleared; opening-hours rows removed (by status change / replaced by the hours file); known closures added and removed; warnings. A re-run on unchanged files reports zero inserted, updated, deactivated and cleared.

Report entries carry severity, code, file, line, column and message; values are shortened to 80 characters. `--report` also writes the report and plan as JSON. Exit codes: `0` success, `1` validation failure, `2` database failure, `3` usage error. Only one import runs at a time (operator procedure; SQLite serialises writers).

### B9. Phase 1.4 migration

One Alembic revision adds the seven columns of §B4.5 and the `(is_active, name_key, id)` index to a database that may already contain destinations. It must not assume the table is empty.

1. Add `location_text`, `website_url`, `image_alt_text`, `image_source_url`, `source_retrieved_on` as nullable columns (no backfill; existing rows have no truthful values).
2. Add `name_key` and `search_text` as nullable columns.
3. Backfill every existing destination: `name_key = fold(name)`; `search_text` from `name`, `short_description`, `description` (and `location_text`, which is `NULL` at this point). If `fold(name)` is empty (a name made only of punctuation, which the importer forbids but older rows might hold), `fold(slug)` is used, so the backfill always satisfies the CHECKs. `fold` is **copied into the migration file**, not imported from application code, so the migration's behaviour never changes when application code does. A parity test runs the frozen copy and the application `fold` over the shared fixtures and every assigned code point and requires identical output (§B7.1). Both columns are `TEXT`, so no backfilled value is truncated or rejected for length.
4. Make both columns `NOT NULL`, add the `<> ''` CHECKs and create the index (SQLite batch mode, which rebuilds the table with foreign keys off and finishes with `PRAGMA foreign_key_check`).
5. Downgrade drops the index, CHECKs and seven columns. Data in those columns is lost; all other data is kept.

On SQLite both rebuilds use the full table definition (`copy_from`), so every pre-existing column, CHECK (including the enum CHECKs), key and index is recreated exactly; a test compares the table definition before upgrade and after downgrade. Offline SQL (`alembic upgrade --sql`) cannot run the Python backfill and is therefore valid only for an empty `destinations` table (the rendered script says so).

Requirements: every existing row, ID, category link, opening-hours row and itinerary reference survives upgrade, downgrade and re-upgrade; no destination is left with an empty `name_key` or `search_text`; every backfilled key equals the application `fold` of its source, in full (tested with a maximal-expansion 150-character name); constraint and index names ≤ 63 characters; `alembic check` reports no drift.

---

### B10. Phase 1.5 migration: `OSRM` travel duration source

*Approved for Phase 1.5; not yet implemented.*

**Source values (`TravelDurationSource`, `app/db/models/enums.py`).**

| Value | Meaning | Written by new code |
|---|---|---|
| `OSRM` | Self-hosted OSRM on OpenStreetMap data (Phase 1.5 onwards). | Yes |
| `ESTIMATED` | Fallback estimator (ITINERARY_ENGINE §5.3). | Yes |
| `ROUTES_API` | **Legacy.** Google Routes API values in itineraries stored before Phase 1.5. | **Never.** Read-only historical provenance. |

```python
class TravelDurationSource(StrEnum):
    ROUTES_API = "ROUTES_API"   # legacy historical Google Routes values; never written by new code
    ESTIMATED = "ESTIMATED"     # fallback estimator
    OSRM = "OSRM"               # self-hosted OSRM on OpenStreetMap data
```

Provenance rules:
- `OSRM` is appended; the existing values and their order are unchanged. The columns stay `VARCHAR(10)` (`OSRM` is 4 characters).
- Historical `ROUTES_API` values are preserved byte for byte. They are never relabelled as `OSRM` or `ESTIMATED` and never set to NULL, by the migration or by any later code.
- New routing results are only `OSRM` or `ESTIMATED`. This is enforced in code: the routing `Leg` value type rejects `ROUTES_API`, and the `/routes/matrix` response schema types `travel_duration_source` as `"OSRM" | "ESTIMATED"` (§C8.1).
- The name `ROUTED` is not used.

**Model-level and database constraints change together.** Both are required; neither alone is sufficient.

| Layer | `itinerary_days.return_duration_source` | `itinerary_stops.travel_duration_source` |
|---|---|---|
| SQLAlchemy model (metadata) | `enum_type(TravelDurationSource, name="return_duration_source", length=10)` renders `CONSTRAINT ck_itinerary_days_return_duration_source CHECK (return_duration_source IN ('ROUTES_API', 'ESTIMATED', 'OSRM'))` | `enum_type(TravelDurationSource, name="travel_duration_source", length=10)` renders `CONSTRAINT ck_itinerary_stops_travel_duration_source CHECK (travel_duration_source IN ('ROUTES_API', 'ESTIMATED', 'OSRM'))` |
| Database (migration) | Same name, same value list | Same name, same value list |
| NULL | Allowed (column nullable; a CHECK on NULL passes) | Allowed |

- `enum_type` (`app/db/types.py`) builds the model CHECK from the enum's values, so appending `OSRM` to the enum changes the model metadata. With `validate_strings=True` the ORM rejects any other string before it reaches the database.
- The migration changes the existing database CHECKs to the same list under the same names (naming convention `ck_%(table_name)s_%(constraint_name)s`, §B4 "Additional CHECK constraints").
- A model-only change would leave migrated databases rejecting `OSRM`. A migration-only change would leave the ORM rejecting `OSRM` and the metadata disagreeing with the database.
- The project's autogenerate comparison, as configured (`compare_type=True` in `migrations/env.py` and `test_migration_matches_models`), does not compare CHECK constraint contents, so `alembic check` alone cannot detect drift between the two. A dedicated test compiles each model CHECK and compares it with the CHECK in the migrated database; no autogenerate configuration change is part of Phase 1.5.
- Every other constraint on both tables keeps its name and definition. On `itinerary_days`: `pk_itinerary_days`, `ck_itinerary_days_day_number_positive`, `ck_itinerary_days_day_window_order`, `uq_itinerary_days_itinerary_id_day_number`, `uq_itinerary_days_id_itinerary_id`, `fk_itinerary_days_itinerary_id_itineraries`. On `itinerary_stops`: `pk_itinerary_stops`, the composite `fk_itinerary_stops_itinerary_day_id_itinerary_days` `(itinerary_day_id, itinerary_id)` (§B4.10), the other foreign keys, unique constraints, the `priority` and `status` enum CHECKs, `ck_itinerary_stops_status_matches_schedule` and the range and non-negative CHECKs.

**Migration** `<date>_<rev>_add_osrm_travel_duration_source.py`, following `7c1e5a9d2b44`:

1. **Upgrade.** Rebuild `itinerary_days` and `itinerary_stops` in SQLite batch mode (`recreate="always"`), with `copy_from` set to a frozen table definition whose names come from `op.f()` and the naming convention (the §B9 technique). Only the two enum CHECKs change, to `IN ('ROUTES_API','ESTIMATED','OSRM')`. There is **no `UPDATE`**: every row, including `ROUTES_API` values, is copied unchanged. The migration finishes with `PRAGMA foreign_key_check`.
2. **Downgrade.**
   - **Offline downgrade is refused.** In offline mode (`alembic downgrade --sql`) the migration cannot inspect whether `OSRM` rows exist. `downgrade()` therefore checks `context.is_offline_mode()` first and raises `RuntimeError` before emitting any SQL; no offline downgrade script is generated, because it could narrow the CHECK over existing `OSRM` rows. Offline *upgrade* still renders, as for every migration (`test_migrations_render_for_postgresql_offline`), because it changes no data.
   - Online, the downgrade first counts the rows where either column is `'OSRM'`. If the count is above zero, the downgrade raises `RuntimeError("Cannot downgrade: <n> itinerary rows use travel/return duration source 'OSRM'; remove or re-source them first.")`. Nothing changes: the transaction rolls back, and the schema, the data and `alembic_version` stay as they were. Narrowing the CHECK would otherwise require relabelling those rows (which falsifies provenance) or nulling them (which discards data).
   - If the count is zero, both tables are rebuilt with the original `IN ('ROUTES_API','ESTIMATED')` under the same names, and `ROUTES_API` and `ESTIMATED` values are copied unchanged.
   - Rolling back the application code also reverts the enum, so model and migration move together.

Phase 1.5 writes no itinerary rows, so in practice the downgrade can only refuse after Phase 1.6 starts writing `OSRM` legs. Existing databases probably hold no `ROUTES_API` rows, but the design and tests preserve them regardless.

**Tests** (`tests/test_travel_source_migration.py`):
- **Setup.** At revision `7c1e5a9d2b44`, seed an itinerary whose days and stops hold `ROUTES_API`, `ESTIMATED` and NULL in both columns. Snapshot every row of `itineraries`, `itinerary_days` and `itinerary_stops`, the row counts, the foreign keys (`PRAGMA foreign_key_list`, including the composite key), the indexes and the CHECK DDL.
- **Upgrade.** Snapshots are identical and `ROUTES_API` is still `ROUTES_API`. The CHECK accepts `ROUTES_API`, `ESTIMATED`, `OSRM` and NULL, and rejects `ROUTED`, `GOOGLE` and `''`. The columns are still `VARCHAR(10)`.
- **Downgrade with no `OSRM` row.** Snapshots are identical, `ROUTES_API` is preserved, and the original CHECK is restored exactly (DDL comparison). `OSRM` is rejected afterwards.
- **Downgrade with one `OSRM` row.** The downgrade raises the error above, and schema, data and `alembic_version` are unchanged.
- **Offline downgrade.** `alembic downgrade --sql` from this revision raises `RuntimeError` and renders no downgrade SQL for it.
- **Re-upgrade.** Snapshots are identical, legacy values are intact, and `alembic check` is clean.
- **Model and database parity.** The enum values are exactly `{ROUTES_API, ESTIMATED, OSRM}`. The compiled model CHECK for each column equals the migrated database CHECK, by name and value list.
- **Code.** Constructing a `Leg` with `ROUTES_API` raises. The routing service produces only `OSRM` or `ESTIMATED`. The API schema rejects `ROUTES_API`, and no endpoint emits it for new results.

---

### B11. Planner 1.2 migration: known weekly closures

*Implemented 23 December 2026 (owner-approved). Not yet applied to `backend/dev.db`; applying it needs a separate owner approval.*

Revision `b3e9f2a71c58` (`20261223_b3e9f2a71c58_add_destination_known_closures.py`), following `7c1e5a9d2b44`:

- **Upgrade** creates `destination_known_closures` (§B4.7a) with its named primary key, foreign key, CHECKs and unique constraint. No existing table, column, constraint or row is changed.
- **Downgrade** drops the table. Its closure rows are lost; all other data is kept.
- **Order of operations.** Apply the migration before running the importer with the Planner 1.2 code. The importer loads and writes the new table on every run, so it fails on a database still at `7c1e5a9d2b44`.

Tests (`tests/test_catalogue_known_closures.py`, `tests/test_migrations.py`, `tests/test_catalogue_migration.py`, `tests/test_database.py`): a database seeded at `7c1e5a9d2b44` keeps every row through upgrade, downgrade and re-upgrade; the new table starts empty; the migrated schema matches the models; the database constraints and the cascade delete are exercised.

---

## Part C — API specification

| Item | Value |
|---|---|
| Style | REST, JSON over HTTPS |
| Base path | `/api/v1` |

FastAPI will publish `/openapi.json` once implemented; this document is the design source the implementation must match.

### C1. Endpoint summary (MVP)

| Method | Path | Auth | Purpose | Requirements | Priority |
|---|---|---|---|---|---|
| GET | `/health` | No | Liveness and DB check | — | M |
| POST | `/auth/register` | No | Create account | FR-001 | M |
| POST | `/auth/login` | No | Obtain tokens | FR-002 | M |
| POST | `/auth/refresh` | Refresh token | Rotate tokens | FR-003 | M |
| POST | `/auth/logout` | Refresh token | Revoke refresh token | FR-004 | M |
| GET | `/users/me` | Yes | Read profile | FR-005 | M |
| PATCH | `/users/me` | Yes | Update display name | FR-005 | M |
| PUT | `/users/me/password` | Yes | Change password | FR-006 | S |
| POST | `/users/me/deletion` | Yes | Delete account (password re-entry) | FR-007 | M |
| GET | `/users/me/preferences` | Yes | Read travel preferences | FR-010, FR-011 | M |
| PUT | `/users/me/preferences` | Yes | Replace travel preferences | FR-010, FR-011 | M |
| GET | `/districts` | No | District list (code constant) | FR-021 | M |
| GET | `/categories` | No | Category list | FR-021 | M |
| GET | `/destinations` | No | List, filter, search | FR-020 – FR-022, FR-024 | M |
| GET | `/destinations/markers` | No | Compact data for all map markers | FR-030 | M |
| GET | `/destinations/{destination_id}` | No | Destination details | FR-023, FR-025, FR-026 | M |
| POST | `/routes/matrix` | Yes | Road distance and driving time from one origin to selected destinations (Phase 6; the prototype's approximate direct distance needs no endpoint, §C8.1) | FR-041, FR-042 | S |
| POST | `/itineraries/generate` | Yes | Generate and save an itinerary | FR-050 – FR-057 | M |
| GET | `/itineraries` | Yes | List own itineraries | FR-060 | M |
| GET | `/itineraries/{itinerary_id}` | Yes | Full itinerary | FR-061 | M |
| PATCH | `/itineraries/{itinerary_id}` | Yes | Rename | FR-062 | M |
| PUT | `/itineraries/{itinerary_id}/schedule` | Yes | Edit schedule; server re-times | FR-063, FR-067 | M |
| DELETE | `/itineraries/{itinerary_id}` | Yes | Delete itinerary | FR-065 | M |

**Removed in the audit:** `GET /destinations/recommended` (the app passes the user's preferred categories to `GET /destinations`), `POST /itineraries/{id}/regenerate` (future), `GET /itineraries/{id}/days/{n}/route` (road polylines are a future enhancement), and `DELETE /users/me` with a request body (replaced by `POST /users/me/deletion`, because request bodies on `DELETE` have no defined semantics and may be dropped by intermediaries).

Search is part of `GET /destinations` (`q`), so filters and search combine in one paginated endpoint. Catalogue endpoints need no authentication because they contain no personal data; guest browsing in the app is a product decision (DEVELOPMENT_PLAN Q-11).

---

### C2. Conventions

#### C2.1 Requests and responses

- `Content-Type: application/json; charset=utf-8`. Unknown request fields are rejected.
- `snake_case` fields. Dates `YYYY-MM-DD`; local times `HH:MM` (24-hour, IST); timestamps ISO 8601 UTC with `Z`.
- Durations in whole **minutes**; distances in **metres**; IDs are positive integers.
- Maximum request body 64 KB (`MAX_REQUEST_BODY_BYTES`): larger bodies get `413 PAYLOAD_TOO_LARGE` before they are fully read, with or without `Content-Length`. Strings are trimmed; control characters rejected.
- Travel mode is always driving in v1 and is not a request field.

#### C2.2 Authentication

- `Authorization: Bearer <access_token>`.
- Access token: JWT, HS256, 30-minute lifetime. Claims: `sub` (user ID), `iat`, `exp`, `ver` (the user's `token_version`), `type: "access"`. The server decodes with an explicit algorithm list (`["HS256"]`), requires all claims, and rejects tokens whose `ver` differs from the user's current `token_version`.
- Refresh token: opaque 256-bit random string, 30-day lifetime, single use, rotated on every refresh, stored only as a SHA-256 hash. Presenting a revoked token revokes its whole family.
- **Client rule:** the Android app serialises refreshes (one in flight; other requests wait and reuse its result). Without this, parallel `401` responses would each present the same refresh token and trigger reuse detection.

#### C2.3 Pagination

Query `page` (≥ 1, default 1) and `page_size` (1–100, default 20). Response: `{ "items": [], "page": 1, "page_size": 20, "total_items": 0, "total_pages": 0 }`.

#### C2.4 Error envelope

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "One or more fields are invalid.",
    "details": [
      { "field": "end_date", "code": "END_BEFORE_START", "message": "end_date must not be before start_date." }
    ],
    "request_id": "6f1c2a9e-..."
  }
}
```

FastAPI's default `{"detail": ...}` responses (including request-validation errors) are converted to this envelope by custom exception handlers. `message` is developer text; the app localises by `code`.

**Exception:** `GET /health` does not use this envelope. Its `503` response keeps the same body shape as its `200` response so monitoring tools can parse both (§C3).

Implementation notes: `request_id` equals the response's `X-Request-ID` header. Validation `details` carry `field`, `code` (the upper-cased Pydantic error type, e.g. `STRING_TOO_SHORT`, `PASSWORD_EQUALS_EMAIL`) and `message`; submitted values are never echoed. Unknown routes return `404 NOT_FOUND` and unsupported methods `405 METHOD_NOT_ALLOWED`. Oversized bodies return `413 PAYLOAD_TOO_LARGE` in this envelope. `415` handling is not yet implemented.

#### C2.5 Common errors

| HTTP | `code` | When |
|---|---|---|
| 400 | `MALFORMED_REQUEST` | Body is not valid JSON |
| 401 | `TOKEN_MISSING` / `TOKEN_INVALID` / `TOKEN_EXPIRED` | Missing, bad (signature, type, `ver` mismatch) or expired access token |
| 404 | `NOT_FOUND` | Unknown route |
| 413 | `PAYLOAD_TOO_LARGE` | Body > 64 KB |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Not JSON |
| 422 | `VALIDATION_ERROR` | Schema or business-rule failure (`details` lists fields) |
| 429 | `RATE_LIMITED` | `Retry-After` header in seconds |
| 500 | `INTERNAL_ERROR` | Unexpected failure; no internals disclosed |
| 503 | `SERVICE_UNAVAILABLE` | Rate-limit storage availability failure: the request is refused rather than unlimited (fail closed, §C2.6); or (*Phase 1.4*) a database **availability** failure on any endpoint, including authentication (see below). `Retry-After: 5`. |
| 503 | `SERVICE_BUSY` | No password-hashing capacity within the wait; `Retry-After: 1` |

**Database availability failures (Phase 1.4).** One global handler returns `503 SERVICE_UNAVAILABLE` only when a classifier recognises a genuine availability or connectivity failure that prevented the operation:

- `sqlalchemy.exc.TimeoutError` — no pooled connection within the pool timeout;
- any `sqlalchemy.exc.DBAPIError` with `connection_invalidated = True` — the dialect detected a dropped connection;
- an `OperationalError` whose driver error is an availability condition — SQLite (`sqlite_errorname`): `SQLITE_BUSY` ("database is locked"), `SQLITE_LOCKED`, `SQLITE_CANTOPEN`, `SQLITE_IOERR` and its extended codes, `SQLITE_FULL`; PostgreSQL (SQLSTATE): class `08` (connection exception), `53300` (too many connections), `57P01`–`57P03` (server shutting down or starting), `55P03` (lock not available).

Everything else keeps its existing handling. `IntegrityError` is handled by the service that expects it (duplicate email → `409`) and is otherwise `500`. `ProgrammingError`, `DataError` and any unrecognised `OperationalError` return `500 INTERNAL_ERROR` — SQLite reports SQL syntax errors and missing tables as `OperationalError`, so the exception class alone is not a signal. The transaction is rolled back; the log records the exception type and classification, never SQL text or parameters. A `503` raised during `COMMIT` cannot prove that nothing was written, so a retried request may meet the earlier write (for example `409 EMAIL_ALREADY_REGISTERED`). The rate limiter uses the same classification and always fails closed: a recognised availability failure of the counter store → `503 SERVICE_UNAVAILABLE`, any other counter-store error → `500 INTERNAL_ERROR`; the request is refused either way, never let through (§C2.6). `GET /health` keeps its own `503` body (§C3). The PostgreSQL SQLSTATE mapping is tested with simulated driver errors only; live PostgreSQL validation is a deployment requirement (DEVELOPMENT_PLAN §B6).

#### C2.6 Rate limits (initial values, configurable)

**Implemented (Phase 1.3.1) — authentication endpoints.** Each limit is a setting in `COUNT/SECONDS` form.

| Endpoint | Scope (setting) | Default | Counts |
|---|---|---|---|
| `/auth/login` | per IP (`RATE_LIMIT_LOGIN_IP_SHORT`) | 30 / 15 min | every attempt |
| | per IP (`RATE_LIMIT_LOGIN_IP_DAILY`) | 200 / day | every attempt |
| | per account (`RATE_LIMIT_LOGIN_ACCOUNT_FAILURES_SHORT`) | 10 / 15 min | failures |
| | per account (`RATE_LIMIT_LOGIN_ACCOUNT_FAILURES_DAILY`) | 50 / day | failures |
| | per IP + account (`RATE_LIMIT_LOGIN_IP_ACCOUNT_FAILURES`) | 5 / min | failures |
| `/auth/register` | per IP (`RATE_LIMIT_REGISTER_IP_HOURLY`) | 5 / hour | every attempt, including invalid bodies |
| | per IP (`RATE_LIMIT_REGISTER_IP_DAILY`) | 20 / day | every attempt |
| `/auth/refresh` | per presented token (`RATE_LIMIT_REFRESH_TOKEN`) | 6 / min | every attempt |
| | per IP (`RATE_LIMIT_REFRESH_IP`) | 300 / hour | every attempt |
| `/auth/logout` | per IP (`RATE_LIMIT_LOGOUT_IP`) | 60 / hour | every attempt |

Semantics:
- **Atomic, race-free:** each check is one `INSERT … ON CONFLICT DO UPDATE … RETURNING count` (consume, then compare), so concurrent requests get distinct counts and exactly *limit* requests pass per window. The update saturates at *limit* + 1, so floods cannot grow counters without bound. Tested with 10–40 parallel connections, repeated.
- **Login sequence:** (1) IP scopes; (2) acquire an Argon2 slot — if none is free, `503 SERVICE_BUSY` and **no failure counter is touched** and no password is verified; (3) consume the account and IP + account failure allowances; (4) verify credentials (read-only); (5) on success clear the failure counters **before** any session exists — if clearing fails, `503` and no session, refresh token or hash upgrade is written; (6) create and commit the session. Wrong credentials keep their counts.
- **Failure scopes are consumed before Argon2:** every login attempt provisionally counts as a failure; at most *limit* attempts per window ever reach password verification, even concurrently (tested: 12 parallel wrong-password logins → 5 verifications).
- **Independent transactions:** every counter update commits on its own connection, so a failed request's rollback never undoes its count.
- **Order:** IP scopes run as route dependencies before body validation errors are reported; account- and token-scoped checks run before any credential work.
- **Canonical identities:** accounts are keyed by the shared canonical email (`app.core.email`), the same form used by registration and login; syntactically invalid emails get a stable fallback key, so unknown and invalid emails are limited exactly like real accounts.
- **Privacy:** subjects are HMAC-SHA256 with `RATE_LIMIT_HMAC_KEY` (separate from the JWT key); raw values never reach the table.
- **429:** `RATE_LIMITED`, one fixed message for every scope (the scope is never disclosed), `Retry-After` = seconds left in the exceeded window (≥ 1).
- **Fail closed:** if the counter store errors, the request is refused — `503 SERVICE_UNAVAILABLE` for a recognised database availability failure (§C2.5), otherwise `500 INTERNAL_ERROR`. A storage failure never lets a request through.
- **No permanent lock-out:** windows expire; the worst case for an attacked account is waiting out its window.
- **Known limitation:** fixed windows allow up to 2 × limit across a window boundary.

**Specified, not yet implemented — later endpoints:**

| Endpoint | Limit | Key |
|---|---|---|
| `/users/me/password`, `/users/me/deletion` | 5 / hour | user |
| `/routes/matrix` | 30 / hour (`RATE_LIMIT_ROUTES_USER`, Phase 1.5) | user |
| Other authenticated endpoints | 120 / minute | user |

**Implemented (Phase 7) — itinerary endpoints**, per authenticated user, with the semantics above (route dependency after authentication and before body validation, so invalid requests count): `/itineraries/generate` 10 / hour (`RATE_LIMIT_ITINERARY_GENERATE_USER`, scope `itinerary_generate_user`); `/itineraries/{id}/schedule` 60 / hour (`RATE_LIMIT_ITINERARY_SCHEDULE_USER`, scope `itinerary_schedule_user`). The other itinerary endpoints, like the users endpoints, have no application-level limit yet ("Other authenticated endpoints" above).

**Public catalogue endpoints (`/districts`, `/categories`, `/destinations`, `/destinations/markers`, `/destinations/{id}`) have no application-level rate limiter (Phase 1.4 decision).** The database-backed limiter costs one write transaction per request, which would turn every public read into a write. They rely instead on bounded queries (`q` ≤ 100 characters and ≤ 5 terms, `page_size` ≤ 100, `page` ≤ 1,000, bounded repeated parameters), HTTP caching (§C6, §C7) and **edge or reverse-proxy rate limiting, which is required before public deployment** (§A9). No Redis and no in-memory limiter. Response times and request volume are monitored; the decision is reassessed if real abuse occurs.

The client IP is `request.client.host`. It comes from a forwarded header only when the request arrives from a configured trusted proxy (Uvicorn `--proxy-headers` with `--forwarded-allow-ips`, never `*`); otherwise it is the socket address (§A7).

There is no global daily routing budget (*removed in Phase 1.5*, ADR-014, ADR-017): OSRM has no per-request cost. Routing load is bounded by the per-user limit, the 21-location limit and the OSRM timeouts.

#### C2.7 Enumerations

| Name | Values |
|---|---|
| `pace` | `RELAXED`, `MODERATE`, `PACKED` |
| `trip_style` | `BASE_CAMP`, `TOURING` |
| `priority` | `HIGH`, `NORMAL` |
| `opening_hours_status` | `VERIFIED`, `UNVERIFIED`, `UNKNOWN`, `ALWAYS_OPEN` |
| `entry_fee_status` | `FREE`, `PAID`, `VARIES`, `UNKNOWN` |
| `visit_duration_basis` | `CURATED`, `CATEGORY_DEFAULT` |
| `travel_duration_source` | `OSRM`, `ESTIMATED`; legacy `ROUTES_API` (read-only; may appear only in itineraries stored before Phase 1.5, §B10). New results never carry `ROUTES_API`. |
| `feasibility_status` | `FEASIBLE`, `FEASIBLE_WITH_WARNINGS`, `INFEASIBLE` |
| `issue.severity` | `INFO`, `WARNING`, `VIOLATION` |
| `unscheduled_reason`, issue `code` | [ITINERARY_ENGINE.md §4.3–4.4](ITINERARY_ENGINE.md#43-unscheduled-reasons) |

---

### C3. Health

`GET /health` — no authentication; checks that the service is running and the database is reachable.

**Successful response — HTTP 200**

```json
{
  "status": "ok",
  "database": "ok",
  "version": "0.1.0"
}
```

**Database unavailable — HTTP 503**

```json
{
  "status": "unavailable",
  "database": "unavailable",
  "version": "0.1.0"
}
```

Rules:

- **Exempt from the error envelope (§C2.4).** Both responses use the body above; the `503` is not wrapped in `{"error": …}`.
- `version` is the application version.
- Each request runs `SELECT 1` on a pooled connection, which is always returned to the pool. Only database (SQLAlchemy) errors produce `503`; any other exception is a defect and is handled by the normal error path.
- The response never contains configuration values, the database URL, credentials or error text. The server log records only the exception type.
- Start-up does not fail when the database is unavailable; the endpoint reports `503` until the database recovers, then `200` again (§A7).

**Phase 1.5 addition (approved, not yet implemented).** Both bodies gain `"routing": "ok" | "unavailable" | "disabled"`. This is an additive change.

- **`disabled`.** `ROUTING_ENABLED=false`; no probe is made.
- **Probe.** Otherwise each request sends `GET {OSRM_BASE_URL}/nearest/v1/{profile}/76.2673,9.9312?number=1` with a 1 s timeout (approved defaults, subject to spikes S1 and S2). The coordinate is fixed and belongs to no user; user coordinates are never used.
- **`ok` / `unavailable`.** `ok` means HTTP 200 with `"code":"Ok"`; anything else is `unavailable`.
- **Status code.** The field is informational: `status` and the HTTP status still depend only on the database.

---

### C4. Authentication

#### C4.1 `POST /auth/register`

Request: `{ "email": "traveller@example.com", "password": "a-long-passphrase", "display_name": "Asha" }`

| Field | Rules |
|---|---|
| email | Valid email, ≤ 254 chars; trimmed, lower-cased |
| password | 10–128 chars; ≠ email |
| display_name | 1–60 chars |

Response `201`:

```json
{
  "user": {
    "id": 17,
    "email": "traveller@example.com",
    "display_name": "Asha",
    "questionnaire_completed": false,
    "created_at": "2027-01-02T10:00:00Z"
  },
  "tokens": {
    "access_token": "<jwt>",
    "token_type": "bearer",
    "expires_in": 1800,
    "refresh_token": "<opaque>",
    "refresh_expires_in": 2592000
  }
}
```

Errors: `409 EMAIL_ALREADY_REGISTERED`, `422`, `429`. (The 409 reveals registered emails; accepted trade-off, DEVELOPMENT_PLAN R-12.)

#### C4.2 `POST /auth/login`

Request `{ "email", "password" }`. Response `200 { "user", "tokens" }`.

Errors: `401 INVALID_CREDENTIALS` — identical for unknown email and wrong password; a dummy Argon2 verification runs for unknown emails to equalise timing. `422`, `429`.

#### C4.3 `POST /auth/refresh`

Request `{ "refresh_token" }`. Response `200 { "tokens" }` with a new access **and** refresh token; the presented token is revoked.

Errors: `401 REFRESH_TOKEN_INVALID` (unknown, expired, revoked). If the token was already rotated, its whole family is revoked first.

#### C4.4 `POST /auth/logout`

Request `{ "refresh_token" }`; no access token required. Response `204`, also for unknown or already-revoked tokens.

#### C4.5 Implemented token behaviour (Phase 1.3)

| Behaviour | Implementation |
|---|---|
| Session | Registration and each login start a new **token family** (`family_id`, UUID). Rotation keeps the family. |
| Rotation (atomic claim) | One conditional `UPDATE refresh_tokens SET revoked_at = now WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > now RETURNING …`, then the successor is inserted and both commit together. Any failure before the commit rolls back both, leaving the old token valid. |
| Concurrent refreshes | The database serialises the conditional `UPDATE`s (SQLite: one writer at a time; PostgreSQL: row lock, then re-check of `revoked_at IS NULL` under READ COMMITTED). Exactly one request rotates; every other request finds the token revoked, is treated as reuse, revokes the family and receives `401` — so the winner's new token is revoked as well. This is why the Android client must serialise refreshes (§C2.2, AC-005). Tested with 2 and 8 parallel connections. |
| Reuse detection | Presenting a revoked token revokes every unrevoked token in its family (committed before the `401`) and logs a warning with the user ID only. |
| Unknown or expired refresh token | `401 REFRESH_TOKEN_INVALID`; nothing changes (expiry does not revoke the family). |
| Logout | Revokes every unrevoked token in the presented token's family, i.e. ends that one session; other sessions continue. |
| Revoke all sessions | Service function `revoke_all_sessions`: increments `users.token_version` (all access tokens invalid) and revokes all the user's refresh tokens in one transaction. Used by password change (§C5.3), whose endpoint is not yet implemented. |
| Access tokens | HS256 only (`none` and other algorithms rejected); required claims `sub`, `iat`, `exp`, `ver`, `type`; `sub` must be a decimal user ID, `ver` a non-negative integer, `type` `access`; `iat` in the future is rejected; no clock leeway. A valid token for a deleted user or with an outdated `ver` returns `TOKEN_INVALID`; an expired one `TOKEN_EXPIRED`. `401` responses carry `WWW-Authenticate: Bearer`. A present but non-Bearer `Authorization` header is `TOKEN_INVALID`; an absent one `TOKEN_MISSING`. |
| Login | Unknown email, syntactically invalid email and wrong password return the same `401 INVALID_CREDENTIALS` body; the first two still run one Argon2 verification against a dummy hash computed at start-up. Emails use the shared canonical form; passwords are never trimmed. Rate limits per §C2.6. |
| Email canonical form | `app.core.email.canonical_email`: email-validator normalisation (Unicode NFC local part, Punycode domains converted to Unicode, no DNS lookups), then lower-cased and NFC-normalised. Used by registration, login and rate-limit keys, so `user@xn--bcher-kva.com` and `USER@bücher.com` are one account. Special-use domains (`.test`, `.localhost`) and trailing-dot domains are invalid. |
| Token responses | Register, login and refresh responses carry `Cache-Control: no-store` and `Pragma: no-cache` (RFC 6749 §5.1). |
| Registration | Duplicate emails (any letter case) return `409 EMAIL_ALREADY_REGISTERED`, including under a concurrent race (unique constraint → `409`). |
| Storage | Refresh tokens: 256-bit random, stored only as SHA-256 hex. Passwords: Argon2id hash only. Verified by tests that scan the SQLite database and WAL files for the raw values. |

Implemented endpoints so far: `POST /auth/register`, `/auth/login`, `/auth/refresh`, `/auth/logout`, and `GET /users/me` (§C5.1) as the first protected route; `GET`/`PUT /users/me/preferences` (§C5.5, §C5.6) since Phase 4.

---

### C5. Users and preferences

#### C5.1 `GET /users/me`

`200 { "id", "email", "display_name", "questionnaire_completed", "created_at" }`. Errors: `401`.

#### C5.2 `PATCH /users/me`

Request `{ "display_name": "Asha K" }`. Email change is not supported in v1. `200` user object. Errors: `401`, `422`.

#### C5.3 `PUT /users/me/password` (Should)

Request `{ "current_password", "new_password" }`. Effects: password re-hashed, `token_version` incremented (all access tokens invalid), all refresh tokens revoked, fresh tokens issued. Response `200 { "tokens" }`.

Errors: `401`, `403 CURRENT_PASSWORD_INCORRECT`, `422`, `429`.

#### C5.4 `POST /users/me/deletion`

Request `{ "password": "current-passphrase" }`. Deletes the user and all owned rows (cascade). Response `204`.

Errors: `401`, `403 CURRENT_PASSWORD_INCORRECT`, `422`, `429`.

#### C5.5 `GET /users/me/preferences`

```json
{
  "preferred_category_codes": ["BACKWATER", "HERITAGE"],
  "pace": "RELAXED",
  "default_day_start_time": "08:30",
  "default_day_end_time": "18:30",
  "questionnaire_completed": true
}
```

#### C5.6 `PUT /users/me/preferences`

Full replacement.

| Field | Rules |
|---|---|
| preferred_category_codes | 0–12 unique existing codes |
| pace | enum |
| default_day_start_time / default_day_end_time | `HH:MM`; window 120–960 min |
| mark_questionnaire_completed | optional boolean; sets completion time once |

Response `200` preferences object. Errors: `401`, `422` (`UNKNOWN_CATEGORY`, `INVALID_TIME_WINDOW`).

*Implemented (Phase 4):* both codes are `details` entries of `422 VALIDATION_ERROR` (§C2.4), on the fields `preferred_category_codes` and `default_day_end_time`. Repeated codes are ignored, as in the catalogue filters (§C7.2); more than 12 values is a schema error (`TOO_LONG`). `preferred_category_codes` is returned in category display order. `mark_questionnaire_completed: false` or absent leaves the completion state unchanged. No rate limit yet (§C2.6, "Other authenticated endpoints").

---

### C6. Reference data

- `GET /districts` → `[ { "code": "ERNAKULAM", "name": "Ernakulam" }, … ]` (14 items, from a code constant).
- `GET /categories` → `[ { "code": "BACKWATER", "name": "Backwaters", "default_visit_minutes": 120, "display_order": 2 }, … ]` by `display_order`, then `code`. Internal category IDs are not exposed; codes are the public identifiers.

Public, no authentication, no query parameters. `/districts` sends `Cache-Control: public, max-age=86400`; `/categories` sends `Cache-Control: public, max-age=3600` (categories change with an import). Errors: `500`, `503`.

---

### C7. Destinations

**Common to all catalogue endpoints (§C6, §C7):** public, no authentication (an `Authorization` header is ignored); `GET` only, no request body; responses built from explicit schemas, never ORM objects — `name_key`, `search_text`, `created_at`, `updated_at`, category IDs and `image_ref` (only the resolved `image_url`) are never returned. Errors use the §C2.4 envelope with `request_id`; invalid parameters return `422 VALIDATION_ERROR` with one `details` entry per field, whose `code` is specific (`UNKNOWN_DISTRICT`, `UNKNOWN_CATEGORY`, `QUERY_TOO_SHORT`, `TOO_MANY_TERMS`, `TOO_MANY_VALUES` or the Pydantic type); unknown query parameters are ignored. Database availability failure (§C2.5) → `503 SERVICE_UNAVAILABLE`; any other failure → `500`. No `429` (no application-level limiter, §C2.6). Successful responses carry the `Cache-Control` value stated per endpoint; error responses carry `Cache-Control: no-store`.

#### C7.1 Destination summary object

```json
{
  "id": 12,
  "slug": "example-heritage-site",
  "name": "Example Heritage Site",
  "short_description": "Curator-written one-line description.",
  "district": { "code": "ERNAKULAM", "name": "Ernakulam" },
  "primary_category": { "code": "HERITAGE", "name": "Heritage" },
  "category_codes": ["HERITAGE", "MUSEUM"],
  "latitude": 9.0,
  "longitude": 76.0,
  "visit_minutes": 90,
  "visit_duration_basis": "CURATED",
  "opening_hours_status": "VERIFIED",
  "image_url": null,
  "image_alt_text": null,
  "is_active": true
}
```

All example values are placeholders, not destination data. `visit_minutes` is the curated value or the primary-category default (unadjusted by pace). `category_codes` is ordered by category `display_order`. `image_alt_text` is non-null whenever `image_url` is. `image_url` is `IMAGE_BASE_URL` + `/` + `image_ref` — always application-controlled storage, never `image_source_url` — and is `null` when the destination has no image or `IMAGE_BASE_URL` is not configured.

#### C7.2 `GET /destinations`

Active destinations only; there is no public `is_active` parameter.

| Param | Rules |
|---|---|
| `q` | Optional. Raw length ≤ 100; after folding (§B7.1) 2–100 characters (`QUERY_TOO_SHORT`) and ≤ 5 space-separated terms (`TOO_MANY_TERMS`). Every term must occur in the destination's name, short description, location text or description, ignoring case and Latin diacritics; `%`, `_` and `\` are literal. |
| `district` | Optional, repeatable, ≤ 14 values (`TOO_MANY_VALUES`); each a valid district code (`UNKNOWN_DISTRICT`); repeats ignored. Several values match **any**. |
| `category` | Optional, repeatable, ≤ 20 values; each an existing category code (`UNKNOWN_CATEGORY`); repeats ignored. Several values match **any** of the destination's categories (primary or secondary). |
| `sort` | `name` (default): `name_key`, `id`. `district`: district code, `name_key`, `id`. `visit_duration`: `visit_minutes` (curated or category default), `name_key`, `id`. Ascending only. |
| `page` | 1–1,000, default 1 (§C2.3, with an upper bound). |
| `page_size` | 1–100, default 20 (§C2.3). |

Filters combine with `AND`. Ordering is total (`id` is the final tie-breaker), so pages are stable while the catalogue is unchanged; an import between two page requests can shift rows (accepted). A page beyond the last returns `200` with `items: []` and the true totals. An empty catalogue returns `200` with `total_items: 0`.

Response `200`: §C2.3 envelope of summaries. `Cache-Control: public, max-age=300`.

The "For you" view (FR-024) is this endpoint called with the user's preferred categories.

#### C7.3 `GET /destinations/markers`

All active destinations in one compact response, ordered by `id`: `{ "items": [ { "id", "name", "latitude", "longitude", "primary_category_code" } ] }`. No parameters, not paginated (DEVELOPMENT_PLAN A-03). Strong `ETag` = quoted SHA-256 of the response body; a matching `If-None-Match` → `304` with no body. `Cache-Control: public, max-age=300`.

#### C7.4 `GET /destinations/{destination_id}`

`destination_id` is an integer 1–2,147,483,647 (otherwise `422`). Returns active **and inactive** destinations (inactive ones may appear in itineraries; `is_active: false`). Unknown ID → `404 DESTINATION_NOT_FOUND`. `Cache-Control: public, max-age=300`. Response `200`: summary plus

```json
{
  "description": null,
  "location_text": null,
  "categories": [ { "code": "HERITAGE", "name": "Heritage" }, { "code": "MUSEUM", "name": "Museum" } ],
  "opening_hours": [
    { "day_of_week": 2, "open_time": "09:00", "close_time": "13:00" },
    { "day_of_week": 2, "open_time": "14:00", "close_time": "17:00" }
  ],
  "closed_days_of_week": [1],
  "known_closed_days_of_week": [],
  "opening_hours_warning": null,
  "entry_fee": { "status": "UNKNOWN", "domestic_adult_inr": null, "foreign_adult_inr": null },
  "website_url": null,
  "notes": null,
  "image": { "url": null, "alt_text": null, "attribution": null, "licence": null, "source_url": null },
  "source": { "name": "Curator-cited source", "url": null, "retrieved_on": "2026-10-20" },
  "last_verified_on": "2026-11-01"
}
```

Opening hours by status (§B5):

| `opening_hours_status` | `opening_hours` | `closed_days_of_week` | `opening_hours_warning` |
|---|---|---|---|
| `VERIFIED` | Verified periods, ordered by day then open time | Derived: weekdays with no period (`[]` if open every day) | `null` |
| `UNVERIFIED` | Provisional periods | `null` — a weekday without periods is **not** closed | `HOURS_UNVERIFIED` |
| `UNKNOWN` | `[]` | `null` — neither closure nor availability is inferred | `HOURS_UNKNOWN` |
| `ALWAYS_OPEN` | `[]` | `null` — no fixed restriction | `null` |

**Known weekly closures** (`known_closed_days_of_week`, *Planner 1.2*). A sorted list of the weekdays (1–7) on which a cited external source states that the destination is closed every week (§B4.7a); `[]` when none is recorded. It is always present, independent of `opening_hours_status`, and never merged into `closed_days_of_week`:

- `closed_days_of_week` is still derived from `VERIFIED` hours only. It stays `null` for `UNVERIFIED`, `UNKNOWN` and `ALWAYS_OPEN`, exactly as in the table above, even when a known closure exists.
- `known_closed_days_of_week` reports a published weekly closure without implying that the rest of the schedule is known or verified. An `UNVERIFIED` destination with `known_closed_days_of_week: [1]` is closed on Mondays; its other weekdays keep their unverified meaning, and a weekday with neither periods nor a known closure is still unknown, not closed.
- An `UNKNOWN` destination may have known closures. Its hours stay unknown (`opening_hours: []`, `HOURS_UNKNOWN`) apart from the closed weekdays.

The field is additive. Destinations without known closures return `[]` and are otherwise unchanged, and the Android app treats a missing field as `[]`.

`image` is `null` when the destination has no image or `IMAGE_BASE_URL` is not configured; `image.url` is resolved as in §C7.1, and `image.source_url` is provenance only. `last_verified_on: null` means never verified; a non-null `source.url` does not imply verification.

---

### C8. Routes

#### C8.1 `POST /routes/matrix` (Should)

*Contract approved for Phase 1.5; not yet implemented.* One origin to 1–20 destinations: at most 21 locations, one OSRM Table request (§A6).

**Before Phase 6 — approximate direct distance (owner decision, 5 December 2026; PRODUCT_REQUIREMENTS FR-041 prototype form).** This endpoint is not built until Phase 6. Until then the Android app meets FR-041 for the Prototype Complete milestone without a backend call: for an origin chosen as a map-picked point or a selected destination, it computes the great-circle (haversine) distance to each selected destination from the coordinates it already holds (`/destinations/markers`) and shows it labelled "Approx. direct distance". No circuity factor is applied and no driving time is shown; the value is never described as road distance or travel distance and implies no routing accuracy. It is not OSM-derived, so it carries no routing attribution of its own; the OpenStreetMap credit still appears wherever the map is shown (NFR-024). Road distance and driving time from this endpoint remain Phase 6 capabilities.

```json
{ "origin": { "latitude": 9.9312, "longitude": 76.2673 }, "destination_ids": [12, 31, 44] }
```

or `{ "origin": { "destination_id": 12 }, "destination_ids": [31, 44] }`. Unknown fields are rejected.

| Field | Rules | Error code |
|---|---|---|
| `origin` | Exactly one form | `INVALID_ORIGIN` |
| Origin coordinates | Finite, inside the Kerala bounding box | `OUTSIDE_SERVICE_AREA` |
| Origin `destination_id` | Must be active | `UNKNOWN_DESTINATION`, `DESTINATION_INACTIVE` |
| `destination_ids` | 1–20 | `TOO_MANY_DESTINATIONS` |
| | Unique | `DUPLICATE_DESTINATION` |
| | Active, and not the origin | `UNKNOWN_DESTINATION`, `DESTINATION_INACTIVE`, `INVALID_ORIGIN` |

Behaviour:
- Authentication is required. The rate limit is `RATE_LIMIT_ROUTES_USER`, 30 per hour per user (§C2.6).
- The backend validates the location count (≤ 21) itself, independently of OSRM's `--max-table-size`. It then builds the points `[origin, d1 … dn]` and requests only the pairs origin → each destination, in one OSRM request with no retry.

Response `200`:

```json
{
  "results": [
    { "destination_id": 31, "route_exists": true,  "distance_meters": 48200, "drive_minutes": 74,   "travel_duration_source": "OSRM" },
    { "destination_id": 44, "route_exists": true,  "distance_meters": 61000, "drive_minutes": 95,   "travel_duration_source": "ESTIMATED" },
    { "destination_id": 52, "route_exists": false, "distance_meters": null,  "drive_minutes": null, "travel_duration_source": "OSRM" }
  ],
  "routing_data_version": "20261124T212123Z-3f9a1b2c4d5e",
  "attribution": { "text": "© OpenStreetMap contributors", "url": "https://www.openstreetmap.org/copyright" },
  "note": "Driving times from OpenStreetMap road data; live traffic and ferry schedules are not included. Estimated values are approximate."
}
```

- `results` are returned in request order.
- `travel_duration_source` is only ever `OSRM` or `ESTIMATED`. This endpoint never returns `ROUTES_API`.
- **Units and rounding.** `drive_minutes` is unbuffered and rounded **up** from OSRM seconds. `distance_meters` is rounded half-up.
- **Unreachable legs.** `route_exists: false`, with null minutes and metres and source `OSRM`, means OSRM found no route although both points snapped within `ROUTING_MAX_SNAP_METERS`. Only a valid OSRM response can produce it.
- **Estimated legs.** A leg is `ESTIMATED` with `route_exists: true` in two cases: either endpoint snapped more than `ROUTING_MAX_SNAP_METERS` (500 m) from the road network, or the whole OSRM call was disabled, unavailable or invalid.
- **`routing_data_version`.** It is the `data_version` carried in the OSRM response that produced the values. It is `null` unless the OSRM call succeeded (engine status `OK`), and also `null` if OSRM's value is missing or malformed (the results are still used). It is never taken from configuration.
- **What is never exposed.** Engine status is not returned; clients see only per-leg sources. No OSRM codes, messages, stack traces, coordinates or snapped locations appear in any response.
- **Privacy.** Origin coordinates are used for this request only and are never stored or logged.
- **Caching.** `Cache-Control: no-store`. Nothing is cached or persisted.

Errors: `401`, `422` (codes above), `429`, and `503 SERVICE_UNAVAILABLE` for database availability only (§C2.5). **The endpoint never fails because of OSRM**: disabled, unavailable or invalid routing gives `200` with `ESTIMATED` legs.

---

### C9. Itineraries

#### C9.1 Itinerary object

```json
{
  "id": 42,
  "title": "Kerala in four days",
  "start_date": "2027-01-12",
  "end_date": "2027-01-15",
  "start_location": { "label": "Example start point", "latitude": 9.9, "longitude": 76.3 },
  "trip_style": "TOURING",
  "pace": "MODERATE",
  "feasibility_status": "FEASIBLE_WITH_WARNINGS",
  "plan_note": "Generated by a heuristic planner: a practical plan that meets your constraints, not a guaranteed best plan.",
  "algorithm_version": "regret2-ls-1.0+3f9a1b2c",
  "version": 1,
  "totals": {
    "travel_minutes": 610,
    "distance_meters": 312000,
    "scheduled_stops": 8,
    "unscheduled_stops": 1,
    "estimated_legs": 0
  },
  "days": [
    {
      "day_number": 1,
      "date": "2027-01-12",
      "day_start_time": "13:00",
      "day_end_time": "19:00",
      "start_point": { "label": "Example start point", "latitude": 9.9, "longitude": 76.3 },
      "departure_time": "13:04",
      "finish_time": "18:25",
      "return_leg": null,
      "issues": [],
      "stops": [
        {
          "stop_id": 501,
          "sequence_number": 1,
          "destination": { "...": "destination summary object (§C7.1)" },
          "priority": "HIGH",
          "leg": { "travel_minutes": 28, "drive_minutes": 24, "distance_meters": 11000, "travel_duration_source": "OSRM" },
          "arrival_time": "13:32",
          "wait_minutes": 0,
          "visit_start_time": "13:32",
          "departure_time": "15:02",
          "visit_minutes": 90,
          "visit_minutes_override": null,
          "issues": []
        }
      ]
    }
  ],
  "unscheduled": [
    { "stop_id": 509, "destination": { "...": "summary" }, "priority": "NORMAL", "reason": "CLOSED_ON_ALL_TRIP_DAYS" }
  ],
  "created_at": "2027-01-02T11:00:00Z",
  "updated_at": "2027-01-02T11:00:00Z"
}
```

`travel_duration_source` in `leg` and `return_leg` is `OSRM` or `ESTIMATED` for legs computed from Phase 1.5 onwards. Itineraries stored earlier may return the legacy value `ROUTES_API` (§B10). Clients must accept all three values and must not treat `ROUTES_API` as an OSRM result. How the app labels legacy legs is decided in Phase 1.6 (DEVELOPMENT_PLAN Q-20).

- `leg.travel_minutes` = planned (buffered); `leg.drive_minutes` = raw.
- `departure_time` = when the traveller leaves the day's start point (may be later than `day_start_time`, ITINERARY_ENGINE §7.1).
- `finish_time`, `totals` and `start_point` are derived on read, not stored.
- `return_leg` (`BASE_CAMP` only): `{ "travel_minutes", "drive_minutes", "distance_meters", "travel_duration_source" }`.
- Issues: `{ "code", "severity", "message" }`.

#### C9.2 `POST /itineraries/generate`

Synchronous; saves the result.

```json
{
  "title": "Kerala in four days",
  "start_date": "2027-01-12",
  "end_date": "2027-01-15",
  "default_day_start_time": "08:00",
  "default_day_end_time": "19:00",
  "day_overrides": [
    { "date": "2027-01-12", "day_start_time": "13:00", "day_end_time": "19:00" }
  ],
  "start_location": { "label": "Example start point", "latitude": 9.9, "longitude": 76.3 },
  "trip_style": "TOURING",
  "pace": "MODERATE",
  "destinations": [
    { "destination_id": 12, "priority": "HIGH" },
    { "destination_id": 31, "priority": "NORMAL" }
  ]
}
```

| Field | Rules |
|---|---|
| title | 1–100 chars |
| start_date | today (IST) or later, ≤ 365 days ahead |
| end_date | ≥ start_date; 1–14 days inclusive |
| default_day_start_time / end_time | optional (defaults from preferences); window 120–960 min |
| day_overrides | optional; ≤ one per date; date in range; window 120–960 min |
| start_location | label 1–120 chars; coordinates inside the Kerala bounding box |
| trip_style | enum |
| pace | optional (default from preferences) |
| destinations | 1–20; unique; existing and active |

If `start_date` is today, day 1's effective start is the later of its window start and the current IST time rounded up to 5 minutes; if that leaves < 60 minutes, day 1 is planned empty with issue `DAY_ALREADY_ENDED`.

Response `201` itinerary object, `Location` header.

Errors: `401`; `422` with details `END_BEFORE_START`, `TRIP_TOO_LONG`, `START_DATE_IN_PAST`, `START_DATE_TOO_FAR`, `INVALID_TIME_WINDOW`, `DUPLICATE_DESTINATION`, `TOO_MANY_DESTINATIONS`, `UNKNOWN_DESTINATION`, `DESTINATION_INACTIVE`, `OUTSIDE_SERVICE_AREA`, `OVERRIDE_OUTSIDE_RANGE`, `DUPLICATE_OVERRIDE`; `429`; `500`; `503 PLANNER_TIMEOUT` (planner safety abort — a defect; nothing is saved and no itinerary is returned).

Generation never fails because destinations do not fit: they are returned as unscheduled. If none fit, the itinerary is still saved with every stop unscheduled. The app disables the generate button while a request is in flight to avoid duplicates.

#### C9.3 `GET /itineraries`

Own itineraries, newest first; paginated. Item: `{ "id", "title", "start_date", "end_date", "trip_style", "feasibility_status", "scheduled_stops", "unscheduled_stops", "updated_at" }`.

#### C9.4 `GET /itineraries/{itinerary_id}`

`200` itinerary object. `404 ITINERARY_NOT_FOUND` also when owned by another user.

#### C9.5 `PATCH /itineraries/{itinerary_id}`

`{ "title": "New title" }`. Does not change `version`. Errors: `401`, `404`, `422`.

#### C9.6 `PUT /itineraries/{itinerary_id}/schedule`

Replaces day assignment, order, visit-duration overrides and day windows. The server keeps the submitted order and re-times with the Scheduler; it reports problems instead of rearranging.

```json
{
  "version": 1,
  "days": [
    {
      "day_number": 1,
      "day_start_time": "13:00",
      "day_end_time": "19:00",
      "stop_ids": [501, 504],
      "visit_minutes_overrides": { "504": 60 }
    },
    { "day_number": 2, "day_start_time": "08:00", "day_end_time": "19:00", "stop_ids": [], "visit_minutes_overrides": {} }
  ],
  "unscheduled_stop_ids": [509],
  "removed_stop_ids": [503]
}
```

Rules:
- Every day of the itinerary appears exactly once.
- Every existing `stop_id` appears exactly once across `days[].stop_ids`, `unscheduled_stop_ids` and `removed_stop_ids`.
- At least one stop must remain (scheduled or unscheduled).
- Overrides: keys are stop IDs in that day; values 10–600 or `null` to clear.
- Routing: legs whose endpoints are unchanged reuse stored values; only changed legs are requested (ITINERARY_ENGINE §7.5).

Response `200` updated itinerary, `version` + 1. Violations (`CLOSED_ON_DAY`, `CLOSES_BEFORE_VISIT_ENDS`, `WAIT_TOO_LONG`, `DAY_WINDOW_EXCEEDED`, `NO_ROUTE`) are saved and returned with `feasibility_status = INFEASIBLE`.

Edits re-time stops with the current Scheduler, whatever algorithm generated the itinerary. From `regret2-lns-1.2`, a stop on one of its destination's known closed weekdays (§B4.7a) gets `CLOSED_ON_DAY`. An itinerary generated with `regret2-lns-1.1` or earlier that placed a destination on such a day therefore becomes `INFEASIBLE` when it is next edited. Its stored `algorithm_version` is never rewritten: it records the algorithm that generated the plan, not the Scheduler that last re-timed it (ITINERARY_ENGINE §7.9).

Errors: `401`, `404`, `409 VERSION_CONFLICT` (`details` carries `current_version`), `422` (`DAY_SET_MISMATCH`, `STOP_SET_MISMATCH`, `UNKNOWN_STOP`, `INVALID_TIME_WINDOW`, `INVALID_OVERRIDE`, `NO_STOPS_REMAIN`), `429`.

#### C9.7 `DELETE /itineraries/{itinerary_id}`

`204`. Errors: `401`, `404`.

#### C9.8 Implementation notes (Phase 7)

*Implemented 6 December 2026 and accepted by the owner with M6 (DEVELOPMENT_PLAN Phase 7)* in `app/api/itineraries.py`, `app/services/itineraries.py`, `app/schemas/itineraries.py` and `app/routing/service.py`. No schema change or migration was needed: the tables (§B4.8 – §B4.10) and `travel_duration_source = ESTIMATED` already existed. Where §C9.1 – §C9.7 leave a gap, the implementation does the following.

- **Travel times.** `RoutingService.matrix()` is estimator-only until Phase 6 (§A5.2, ITINERARY_ENGINE §5.3): engine status `DISABLED`, every leg `ESTIMATED` with the `TRAVEL_TIME_ESTIMATED` warning, so every itinerary is at least `FEASIBLE_WITH_WARNINGS`. Generation makes one matrix request (start + destinations); an edit makes at most one request, for the legs whose endpoints changed (ITINERARY_ENGINE §7.5). The estimator constants come from the planner configuration, so `algorithm_version` covers them. Phase 6 adds OSRM behind the same method without an API change; `OSRM` legs also need the §B10 enum change before they can be stored.
- **Validation.** Every `422` detail found is reported in one response. `destinations` must have at least one entry (schema code `TOO_SHORT`); `priority` is required. `UNKNOWN_DESTINATION` and `DESTINATION_INACTIVE` name the entry (`destinations.<i>.destination_id`). The service area is the importer's Kerala bounding box (latitude 8.0–13.0, longitude 74.5–77.6). Missing `default_day_start_time`, `default_day_end_time` and `pace` are taken from the user's preferences.
- **Visit durations.** The pace-adjusted duration is capped at 600 minutes, the stored maximum (ITINERARY_ENGINE §5.1); the cap can apply only to curated durations of 482 minutes or more at `RELAXED` pace. The 600-minute limit is kept everywhere — the `CHECK` constraints, the importer, schedule overrides and the app's editor (owner decision, 8 December 2026). A scheduled stop whose duration was capped carries the INFO issue `VISIT_DURATION_CAPPED`, recalculated on every generation and schedule save; a user override is used exactly and is never capped, and unscheduled stops carry no issues. The capped value is a planning value, not the curated duration — the destination summary's `visit_minutes` still shows the curated value. Unscheduled stops store the duration that was planned for them.
- **"Today".** IST is a fixed UTC+05:30 offset. The rule applies to generation and to edits when `start_date` is today.
- **Schedule edits.** `version` is checked first (`409 VERSION_CONFLICT`, `details[0].current_version`), then the body. The version is claimed with a conditional `UPDATE … WHERE version = :submitted`, so of two concurrent edits only one succeeds. Rows are rewritten in place in one transaction (stops are detached from their days, then re-attached), so **stop IDs stay stable across edits**; removed stops are deleted. Override keys must be stop IDs in that day (`INVALID_OVERRIDE`); an absent key keeps the existing override, `null` clears it. A stop the user moves to `unscheduled_stop_ids` has `reason: null`; a stop the planner left unscheduled keeps its reason while it stays unscheduled. An order whose day would end after 23:59 cannot be stored as wall-clock times and is rejected with `422` detail `DAY_PAST_MIDNIGHT` (added in Phase 7); nothing is saved.
- **Inactive destinations.** `DESTINATION_INACTIVE` (WARNING) is added on read to scheduled stops whose destination has been deactivated; it raises a stored `FEASIBLE` to `FEASIBLE_WITH_WARNINGS` in both the object and the list. Edits still re-time such stops.
- **Derived values.** `departure_time` = first stop's `visit_start_time` − its leg's `travel_minutes`; `finish_time` = last stop's `departure_time` (+ return leg for `BASE_CAMP`); `totals.estimated_legs` counts `ESTIMATED` legs with a route, including return legs.
- **Safety abort.** `503 PLANNER_TIMEOUT` after `PLANNER_SAFETY_TIMEOUT_SECONDS`; logged at ERROR with an input hash, the `algorithm_version` and `evaluations_used`; nothing is saved.
- **Caching.** Success and error responses carry `Cache-Control: no-store`.

---

## Part D — Architecture decision records

Each record states context, decision, alternatives and consequences.

**Status values:** *Accepted (constraint)* — fixed by the project brief; *Proposed* — recommended in Phase 0, becomes *Accepted* when the owner approves it; *Superseded* — replaced.

| ADR | Title | Status |
|---|---|---|
| 001 | Native Android instead of cross-platform | Accepted (constraint) |
| 002 | Java with XML Views | Accepted (constraint) |
| 003 | Python FastAPI backend | Accepted (constraint) |
| 004 | SQLite for development, PostgreSQL-portable schema with Alembic | Accepted (constraint) + Proposed (Alembic) |
| 005 | Google Routes API (Compute Route Matrix) instead of the legacy Distance Matrix API | Superseded by ADR-017 (Phase 1.5) |
| 006 | Backend-mediated Google API access with two restricted keys | Superseded by ADR-017 for routing; Android Maps SDK key no longer planned (tile key decided with the tile provider, Q-07) |
| 007 | CSV files as source of truth with an idempotent import command | Proposed |
| 008 | Modular monolith backend without a repository layer | Proposed |
| 009 | Regret-2 insertion + local search planner with a deterministic budget | Proposed |
| 010 | Short-lived JWT access tokens with rotating refresh tokens | Proposed |
| 011 | Argon2id password hashing | Proposed |
| 012 | Traffic-unaware routing with a calibrated planning buffer | Proposed (amended in Phase 1.5) |
| 013 | Kerala-local time model | Proposed |
| 014 | Fallback estimator and daily Routes budget; persistent cache deferred | Proposed (amended in Phase 1.5: daily Routes budget removed, ADR-017) |
| 015 | Minimal MVP scope and schema | Proposed |
| 016 | Database-backed rate limiting | Accepted (Phase 1.3.1) |
| 017 | Self-hosted OSRM on OpenStreetMap data for routing | Accepted (Phase 1.5 architecture) |

### ADR-001 — Native Android instead of cross-platform

**Context.** The original project was a native Android app; the audience is predominantly on Android; the project demonstrates native Android engineering.

**Decision.** Native Android. No React Native, Flutter, Kotlin Multiplatform or web client.

**Alternatives.** Flutter / React Native (iOS not a goal; map support via plugins); PWA (weaker maps, location and offline behaviour).

**Consequences.** Direct use of Maps SDK, accessibility services and platform APIs; no iOS version.

---

### ADR-002 — Java with XML Views

**Context.** Google recommends Kotlin + Compose for new apps; the brief specifies Java + XML, matching the original project and the developer's skills.

**Decision.** Java (language level 17) with XML layouts, ViewBinding, AndroidX ViewModel/LiveData, Material Components.

**Alternatives.** Kotlin + Compose; Kotlin + XML.

**Consequences.** More boilerplate; Java-friendly libraries only (Retrofit, Glide, LiveData); no coroutines. `minSdk 26` gives `java.time` without desugaring. Kotlin can be introduced later in the same module.

---

### ADR-003 — Python FastAPI backend

**Context.** A backend is needed for accounts, the catalogue, protected routing and itinerary generation.

**Decision.** Python, FastAPI, Pydantic v2, Uvicorn.

**Alternatives.** Django + DRF (heavier; its admin invites a second catalogue edit path); Flask (more glue for validation/OpenAPI); Spring Boot (heavier for a solo project); Firebase (still needs server code for the planner and key protection).

**Consequences.** Typed schemas produce OpenAPI, which is checked against TECHNICAL_DESIGN Part C. Synchronous SQLAlchemy in FastAPI's thread pool keeps code simple.

---

### ADR-004 — SQLite for development, PostgreSQL-portable schema with Alembic

**Context.** Development should need no database server; deployment needs concurrent writes and backups.

**Decision.** SQLite locally, PostgreSQL deployed. SQLAlchemy 2.x; Alembic for every schema change; portable types and `VARCHAR` + `CHECK` enumerations; SQLite `PRAGMA foreign_keys = ON` and WAL.

**Alternatives.** PostgreSQL everywhere (Docker on Windows); SQLite in production (ephemeral PaaS disks); `create_all()` without migrations.

**Consequences.** Dialect differences (time storage, non-ASCII `LIKE` case-folding) must be tested against PostgreSQL before deployment (Phase 10).

---

### ADR-005 — Google Routes API (Compute Route Matrix) instead of the legacy Distance Matrix API

> **Superseded by ADR-017 (Phase 1.5).** Kept for history. The Google Routes API is no longer used for new routing; ADR-017 is the current approved routing architecture. Any stored `ROUTES_API` values are preserved as legacy provenance and never relabelled (§B10).

**Context.** The original app used the Distance Matrix API, designated Legacy on 1 March 2025 and unavailable to new Cloud projects. The Routes API replaces it.

**Decision.**
- The backend uses **Compute Route Matrix** only, with latitude/longitude waypoints, `travelMode: DRIVE`, `routingPreference: TRAFFIC_UNAWARE` and a strict field mask.
- One request per generation: (n + 1)² ≤ 441 elements for n ≤ 20, inside the documented 625-element limit.
- Schedule edits request only legs whose endpoints changed.
- **Compute Routes** (road polylines) is not used in the MVP. If added later, requests stay at ≤ 10 intermediate waypoints (more moves the request to the Pro SKU).
- `optimizeWaypointOrder` is not used: it orders a single route only and ignores opening hours and days; ordering is the planner's job.

**Alternatives.** Legacy APIs (unavailable); self-hosted OSRM/GraphHopper on OpenStreetMap (no per-request cost, but hosting and unverified Kerala road data — kept as a fallback option if billing becomes a problem); straight-line estimates only (misleading; kept only as fallback, ADR-014).

**Consequences.** A billing-enabled Google Cloud project is needed from Phase 6. Only one Google routing method must be integrated and tested.

---

### ADR-006 — Backend-mediated Google API access with two restricted keys

> **Superseded by ADR-017 for routing (Phase 1.5).** Kept for history. ADR-017 is the current approved routing architecture. There is no server routing key: OSRM is private, and the app never calls it. The backend-mediated, authenticated, rate-limited boundary for routing remains. The Android Maps SDK key is no longer planned (the map will use MapLibre Native, §A4); any tile key is decided with the tile provider (DEVELOPMENT_PLAN Q-07).

**Context.** The Maps SDK needs a key in the APK; any APK key can be extracted. Routes calls are billed per element.

**Decision.**
1. **Android key** for Maps SDK only, restricted to the app's package and certificate SHA-1s (debug, upload, Play App Signing), injected from an untracked properties file via the Secrets Gradle Plugin.
2. **Server key** for Routes API only, restricted by API and — where the host has a stable egress IP — by IP; held in the backend environment; never logged or returned.
3. The app never calls Routes directly; routing goes through authenticated, rate-limited, bounded endpoints and a daily element budget.
4. Before enabling Routes: billing budget alerts (which notify but do not cap) and Google-side quota limits (exact per-day capping options to be confirmed, Q-16).

**Alternatives.** One unrestricted key in the app — rejected.

**Consequences.** The backend is the single cost-control point.

---

### ADR-007 — CSV files as source of truth with an idempotent import command

**Context.** The catalogue is hand-curated and must be traceable; no admin UI.

**Decision.** `data/categories.csv`, `data/destinations.csv`, `data/destination_opening_hours.csv` are the source of truth for the values they contain. A CLI validates every row, upserts in one transaction keyed by `slug`/`code`, and supports `--dry-run`, `--strict` and `--report`; it prints checksums and counts. *Amended in Phase 1.4:* the import is an upsert/patch, not a declarative snapshot of the database; an empty cell preserves the stored value and only the reserved token `__CLEAR__` clears an optional field; slugs missing from the file are reported and left unchanged, and are deactivated only with `--deactivate-missing` (§B8.3, §B8.4). No import-audit table; Git history records CSV changes. *Amended for Planner 1.2 (23 December 2026):* an optional fourth file, `data/destination_known_closures.csv`, holds known weekly closures; the importer checks its evidence IDs against `data/curation/evidence_log.csv`, read-only (§B8.2).

**Alternatives.** Admin panel; SQL seed files; spreadsheet API. Empty-cell-clears semantics and automatic deactivation of missing slugs were rejected: a truncated or partial export could silently erase data or hide destinations.

**Consequences.** Every catalogue change is a reviewable diff; re-runs are safe; destinations are never hard-deleted. Because empty cells preserve values, a database built from scratch can differ from a long-lived one where the CSV omits stored values; the dry-run's database-only report exposes those values.

---

### ADR-008 — Modular monolith backend without a repository layer

**Context.** The brief lists six services.

**Decision.** One FastAPI app and one database, organised as modules (auth, users, destinations, routing, itineraries) plus a framework-independent planner package. Services use the SQLAlchemy session directly; there is no separate repository layer.

**Alternatives.** Microservices (service discovery, inter-service auth, distributed transactions); repository pattern over the ORM (pass-through code without benefit at this size).

**Consequences.** Simple deployment and transactions. Tests use a real SQLite database rather than mocked repositories.

---

### ADR-009 — Regret-2 insertion + local search planner with a deterministic budget

**Context.** Itinerary generation is a Team Orienteering Problem with Time Windows (NP-hard) and must be explainable, testable, deterministic and fast for n ≤ 20, D ≤ 14.

**Decision.** `regret2-ls-1.0` (ITINERARY_ENGINE §7): one Scheduler defines validity; regret-2 insertion places HIGH stops first; deterministic local search improves the plan; lexicographic objective. Search stops after a fixed number of Scheduler evaluations, not after a time limit, so output is identical on any machine for the same inputs and configuration; the configuration fingerprint is stored in `algorithm_version`. A wall-clock safety abort (default 15 s) exists only for defects: it raises an error (`503 PLANNER_TIMEOUT`), saves nothing and never substitutes a construction-only or partial plan.

**Alternatives.** Nearest neighbour; sequential greedy; metaheuristics; exact MILP/DP; OR-Tools now (ITINERARY_ENGINE §6).

**Consequences.** No new runtime dependency. Optimality never claimed; quality measured against brute force on small instances. Performance per evaluation must be measured in Phase 5 and the budget tuned.

---

### ADR-010 — Short-lived JWT access tokens with rotating refresh tokens

**Context.** Mobile users expect to stay logged in; long-lived bearer tokens are hard to revoke.

**Decision.**
- Access token: JWT (PyJWT, HS256, explicit algorithm list), 30 minutes, with a `ver` claim equal to `users.token_version`; a password change increments `token_version`, invalidating every outstanding access token exactly.
- Refresh token: opaque 256-bit value, 30 days, stored as SHA-256, single use with rotation, grouped by `family_id`; presenting a revoked token revokes the family.
- Android: tokens encrypted with a Keystore AES-GCM key; the storage file is excluded from backup; decryption failure forces login. The OkHttp `Authenticator` is single-flight so concurrent `401`s cause one refresh.

**Alternatives.** Long-lived JWT only; cookie sessions; external identity provider.

**Consequences.**
- Access tokens remain valid up to 30 minutes after logout (accepted).
- If a refresh response is lost in transit after the server rotated the token, the client still holds the old token; its next refresh triggers reuse detection and forces login. Accepted for the MVP as rare and safe-failing.
- `token_version` avoids timestamp-precision problems that `password_changed_at` comparisons would have.

---

### ADR-011 — Argon2id password hashing

**Decision.** Argon2id (`pwdlib[argon2]` or `argon2-cffi`) with library-recommended parameters; re-hash on login when parameters change; dummy verification for unknown emails.

**Alternatives.** bcrypt (72-byte limit); PBKDF2 (not memory-hard); `passlib` (unmaintained).

**Consequences.** Tens of milliseconds and some memory per login; login is rate-limited.

---

### ADR-012 — Traffic-unaware routing with a calibrated planning buffer

**Context.** Plans are usually made days ahead. Traffic-aware requests are billed at the Pro SKU and, for `TRAFFIC_AWARE_OPTIMAL`, limited to 100 matrix elements.

**Decision.** `TRAFFIC_UNAWARE` with `travel = ceil(drive × 1.15) + transition(pace)`. The 1.15 factor is a placeholder, calibrated once in Phase 6 by comparing traffic-unaware and traffic-aware durations for about 30 representative pairs at typical departure times.

**Alternatives.** Traffic-aware per leg (costly and circular: departure times depend on the plan).

**Consequences.** Systematic error at peak times, bounded by calibration.

*Amended in Phase 1.5 (ADR-017).* Drive durations now come from OSRM's car profile, which uses static per-road-class speeds and no traffic, so the decision's traffic-unaware basis holds. The calibration method above relied on Google traffic-aware durations and is no longer available. The calibration source and method are decided in Phase 1.6 (DEVELOPMENT_PLAN Q-17); 1.15 stays a placeholder until then.

---

### ADR-013 — Kerala-local time model

**Decision.** Planning times are IST wall-clock `HH:MM`; the planner uses integer minutes since midnight; audit timestamps are UTC; the app shows Kerala time regardless of device time zone. "Today" is evaluated in IST.

**Consequences.** No time-zone conversion in planning; single-region only.

---

### ADR-014 — Fallback estimator and daily Routes budget; persistent cache deferred

> *Amended in Phase 1.5 (ADR-017).*
>
> - **Budget removed.** The daily element budget and `ROUTES_DAILY_ELEMENT_BUDGET` are removed, because OSRM has no per-request cost.
> - **Estimator triggers.** The estimator is used when routing is disabled, OSRM is unavailable, the response is invalid, or a point snaps too far from the road network. Minutes are rounded up.
> - **Calibration.** Deferred to Phase 1.6; reference and method decided then (DEVELOPMENT_PLAN Q-17).
> - **Cache.** It stays deferred, now pending the ODbL question (Q-03).
>
> The text below is the original Phase 0 decision.

**Context.** Matrix elements are billed. Google's permitted retention for Routes results is unconfirmed (Q-03). The Routes API can fail or hit quota.

**Decision.**
- No persistent travel-time cache in the MVP.
- A daily element budget (`ROUTES_DAILY_ELEMENT_BUDGET`, IST day, in-process counter) caps backend Routes usage; beyond it, estimates are used.
- Missing values come from a haversine-based estimator (circuity 1.4, 35 km/h, calibrated in Phase 6), always flagged `ESTIMATED`.
- Saved itineraries keep per-leg route values so edits re-request only changed legs; this retention is also subject to Q-03.

**Alternatives.** Destination-pair cache now (terms unconfirmed); precomputed full matrix (large one-off cost, same terms question); failing requests when Google is unavailable (poor resilience).

**Consequences.** Every fresh generation costs (n + 1)² elements. With roughly 10,000 free Essentials elements per month at global pricing (to be re-verified), that is about 22 maximum-size generations or about 120 eight-destination generations per month. Acceptable for development and demonstration; revisit with real usage.

---

### ADR-015 — Minimal MVP scope and schema

**Context.** The first documentation draft included features whose value did not justify their cost for a solo-built first version.

**Decision.**
- **Deferred:** traveller-origin preference, maximum daily travel time, meal break, regenerate, road polylines, add-destination-while-editing, persistent travel-time cache, import audit table, password reset by email.
- **Schema:** preferences merged into `users`; districts as a checked code; `primary_category_id` replaces a partial unique index; derived totals computed on read. 14 tables → 10.
- **API:** 26 endpoints → 23, with `DELETE /users/me` (body) replaced by `POST /users/me/deletion`.

**Consequences.** Smaller migrations, fewer tests, one Google method. Deferred items are listed in PRODUCT_REQUIREMENTS §4.10 and can be added without breaking `/api/v1` (additive fields and endpoints).

---

### ADR-016 — Database-backed rate limiting

**Context.** Authentication endpoints needed limits that work across several workers and instances, without process-local memory, configurable per scope, and safe under concurrency. Redis-backed and database-backed counters were compared during the Phase 1.3 security review.

**Decision.** Fixed-window counters in the application database (`rate_limit_counters`, §B4.11): one atomic `INSERT … ON CONFLICT DO UPDATE … RETURNING` per check, in its own short transaction; subjects stored as HMAC-SHA256 with a dedicated key; fail closed on storage errors (503 for availability failures, otherwise 500; *amended in Phase 1.4*); a scheduled cleanup command; a `RateLimitStore` interface so Redis can replace the database store without touching callers. This adds an eleventh, operational table to the ten-table product schema (ADR-015).

**Alternatives.** Redis (fast, native expiry, mature libraries, but a new service, credentials, failure domain and local-development dependency at portfolio scale); process-local limiter (wrong with multiple workers); edge-only limiting (cannot key by account; complementary, not a replacement).

**Consequences.** No new infrastructure or dependency; one small write per counted request on authentication endpoints; SQLite serialises these writes (development only); expired rows need the cleanup command; fixed windows allow up to 2 × limit across a boundary. Revisit Redis if request volume or the number of instances grows substantially.

---

### ADR-017 — Self-hosted OSRM on OpenStreetMap data for routing

**Status.** Accepted (Phase 1.5 architecture). Supersedes ADR-005 and the routing part of ADR-006.

**Context.** Using the Google Routes API needed a billing account, a server key, a daily budget and quota management. Its retention terms for saved itinerary legs and caches were also unconfirmed (Q-03). The project needs a directed drive-time and distance matrix for at most 21 Kerala locations per request.

**Decision.**
- **Engine and data.**
  - Routing uses **OSRM v26.11.0**, self-hosted in Docker. The image `ghcr.io/project-osrm/osrm-backend:v26.11.0-debian` is pinned by digest.
  - The algorithm is CH, with the bundled car profile.
  - The data is the Geofabrik India Southern Zone extract, unclipped. It is accepted only after spike S1 confirms coverage and resources.
  - Data is prepared manually with `osrm/prepare.ps1`. The composite routing data version is passed to `osrm-extract --data_version`, so OSRM returns it in every response.
- **Boundary.**
  - The FastAPI backend is the only app-facing routing API. The Android app never calls OSRM.
  - OSRM listens on `127.0.0.1` locally and on a private network in deployment, and has no authentication.
- **Requests.**
  - Each matrix call makes one Table-service `POST` with a JSON body, with no retries. Timeouts: connect 0.5 s, read 2.0 s, write 1.0 s, pool 0.5 s.
  - OSRM is configured with `--max-table-size 21`. OSRM documents this as the maximum locations supported in a distance-table query, but its implementation checks that sources × destinations does not exceed 21² (441 cells); the option does not directly cap the total number of coordinates. The backend independently enforces at most 21 total locations, including the origin. A full table using 21 locations produces a 21 × 21 matrix (441 cells).
  - Plausibility bounds: distance ≤ 2,000,000 m, duration ≤ 172,800 s (48 h).
  - `/health` probes OSRM with a fixed-coordinate `GET /nearest` (1 s timeout), never with user coordinates; the result is informational.
  - These operational values are approved defaults, subject to spikes S1 and S2.
  - The whole response is validated; any failure means every leg is estimated.
  - The snap threshold is 500 m per point. A null cell with good snaps is an unreachable leg (`route_exists: false`, source `OSRM`).
- **Privacy.**
  - OSRM runs with `--verbosity WARNING` and `DISABLE_ACCESS_LOGGING=1`, because its INFO access log appends POST bodies, coordinates included.
  - The backend logs routing outcomes only, never coordinates, bodies or OSRM messages.
- **Provenance.**
  - `OSRM` is a new `travel_duration_source`. `ROUTES_API` stays as a legacy, read-only value and is never relabelled.
  - The schema migration changes the model and database CHECKs together. Its downgrade refuses while `OSRM` rows exist (§B10).
- **Attribution.** A visible, linked "© OpenStreetMap contributors" credit is required wherever OSM-derived routing values or maps are shown (PRODUCT_REQUIREMENTS NFR-024). The API returns it with every matrix response.
- **Phase 1.5 scope.**
  - Backend only.
  - Not in Phase 1.5: Android routing implementation, MapLibre implementation, tile-provider selection, route geometry, itinerary generation, routing persistence, routing cache, and calibration (Phase 1.6).
  - Straight connector lines stay (FR-033); route polylines are deferred.
- **Gates.** Spike S1 (resource and data preparation, including Southern Zone coverage) and spike S2 (OSRM POST format, privacy and logging, client behaviour) are mandatory and must pass before any routing-client code. Both belong to DEVELOPMENT_PLAN Phase 6, the plan phase that technical milestone Phase 1.5 delivers.

**Alternatives.**
- Google Routes API (ADR-005): billing, keys and unconfirmed retention terms.
- OSRM with MLD: the upstream default, but CH also supports the Table service and suits small matrices.
- A third-party hosted routing API: it would send user coordinates to a third party.
- Straight-line estimates only: kept as the fallback (ADR-014).

**Consequences.**
- No per-request cost and no routing key.
- An extra container to host, estimated at roughly 1 GB or more of memory; spike S1 measures it.
- Durations use static profile speeds without traffic; calibration is in Phase 1.6.
- Ferry times come from tags or a nominal speed, not schedules (ITINERARY_ENGINE L-07).
- Data updates are manual reprocessing runs.
- Whether stored OSM-derived legs form an ODbL Derivative Database is open (Q-03, Phase 1.6).
- Any OSRM image change requires re-running spike S2's logging checks.
