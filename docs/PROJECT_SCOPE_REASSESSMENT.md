# Project Scope Reassessment — Kerala Explorer

| Item | Value |
|---|---|
| Date | 5 December 2026 |
| Status | **Decided by the owner, 5 December 2026.** Written as a proposal; the owner's decisions on REC-01 – REC-10 and on Phase 4 acceptance are recorded in [Owner decisions](#owner-decisions-5-december-2026) below and have been applied to DEVELOPMENT_PLAN, TECHNICAL_DESIGN, ITINERARY_ENGINE, the curation guide and the README. Sections 1–12 are kept as written, as the record of the reasoning; where a decision modified or rejected a recommendation, the decision table governs and the affected passage carries a note. |
| Inputs | README, PRODUCT_REQUIREMENTS, TECHNICAL_DESIGN, ITINERARY_ENGINE, DEVELOPMENT_PLAN, `data/CURATION_GUIDE.md`, the Kochi pilot records in `data/curation/`, and the current `backend/` and `android/` code |

Two labels are used throughout:

- **Approved:** an existing decision recorded in the project documents at the time of writing.
- **REC-nn:** a recommendation from this reassessment. Its outcome is in the decision table below.

---

## Owner decisions (5 December 2026)

| ID | Outcome | Decision as approved |
|---|---|---|
| REC-01 | **Approved, modified** | Q-01 is decided: a prototype catalogue of about 16 destinations in 3–4 geographically connected districts forming a plausible travel region, covering at least 8 categories. Nearby attractions are **not** deliberately included merely to exercise proximity warnings (this replaces "Include one or two nearby pairs" in §5, criterion 1). The 40–60 destinations across all 14 districts proposal is withdrawn. |
| REC-02 | **Approved** | The catalogue is a small, curated prototype dataset intended to demonstrate the application's functionality. It is not an authoritative tourism guide, a comprehensive directory or a commercial tourism service. |
| REC-03 | **Approved** (with REC-04) | Practical representative coordinates are permitted for the prototype: the visitor entrance when reliably available, otherwise a defensible point at or within the attraction. Entrance-level coordinates remain the production-quality target. Approximate positions are documented honestly, and a representative point is never presented as a verified visitor entrance. The existing coordinate confidence and review principles are kept where relevant. |
| REC-04 | **Approved, conditionally** (with REC-03) | Wikidata P625 coordinates published under CC0 may be used for the prototype even if the underlying historical source cannot be traced. Conditions: record the QID, the available reference information (or that none is available) and the access date; exclude known prohibited or unacceptable provenance, including Google Maps and ISRO Bhuvan; no OSM-derived coordinates without a separate explicit licensing-policy approval (Q-22); assess whether the coordinate plausibly represents the attraction; document provenance limitations; coordinate availability is not verification; no legal claims and no implication of independent verification. |
| REC-05 | **Approved** | Lightweight evidence: the existing CSV templates and their structure are unchanged; only the minimum set of columns and field groups is mandatory for prototype curation; no exhaustive field-by-field institutional provenance research. |
| REC-06 | **Approved** | Publicly available official information is sufficient to document hours and fees. Insufficient or conflicting information stays `UNVERIFIED` or `UNKNOWN` under the existing policy. Operator confirmation, emails, calls, field visits and institutional approvals are not required. The meanings of `VERIFIED`, `UNVERIFIED`, `UNKNOWN` and `last_verified_on` are unchanged. The operator-correspondence and field-verification files are kept unchanged as historical records. |
| REC-07 | **Rejected** | The reviewed-warnings register (`data/curation/reviewed_warnings.csv`) and the existing warning-handling and dry-run acceptance policy (TECHNICAL_DESIGN §B8.5; curation guide §12) stay unchanged. No one-line owner note replaces a register entry. |
| REC-08 | **Approved, conditionally** | Mattancherry Palace: **Hold**, deferred from the prototype catalogue because of its known coordinate-provenance issue. Paradesi Synagogue: retained as a candidate, subject to the prototype evidence and coordinate policy. Hill Palace Museum: retained, subject to a defensible representative coordinate. Cherai Beach: retained only if a defensible representative coordinate can be established. No evidence is invented, no other status changes automatically, and no destination record is created by this decision. |
| REC-09 | **Approved** | Phase 7 (itinerary API) proceeds on the existing estimated-travel-time approach; its dependency on Phase 6 is removed. Estimated travel times stay labelled as estimates and are never described as road travel durations. OSRM (Phase 6) remains a deferred future capability, and the original MVP requirement for road travel durations (PRODUCT_REQUIREMENTS FR-051) is unchanged. |
| REC-10 | **Approved, modified** | A separate **Prototype Complete** milestone is introduced. It does not replace, redefine or weaken the MVP completion criteria ("the MVP is complete at the end of Phase 8 — all Must requirements"), which still include road travel durations. Prototype Complete means a working demonstration with accounts and authentication, a small real-world catalogue, discovery and selection, itinerary generation with clearly labelled estimated travel times, demonstrable end-to-end journeys, and honest documentation of limitations. |
| Phase 4 | **Approved** | The implemented Phase 4 functionality (M3, M4, preferences and settings, "For you", selection) is accepted for continued prototype development on the basis of the completed emulator validation. Physical-device validation and the Accessibility Scanner assessment move to Phase 9; neither is claimed as done, and neither blocks Phase 7 or Phase 8. |

**Final owner decisions and clarifications (5 December 2026, after the first documentation pass):**

| Item | Decision |
|---|---|
| FR-041 | Approved for Prototype Complete as a straight-line distance between the origin's and each destination's coordinates, labelled "Approx. direct distance"; never described as road or travel distance and implying no routing accuracy. Road distance (OSRM) stays a Phase 6 capability. |
| Prototype Complete accounts | Includes registration, login, logout and authenticated account access. Excludes profile editing and account deletion, which are not prerequisites, keep their original requirements and are not claimed as implemented. This narrows REC-10's original criterion 1. |
| Q-22 | Kept open for OpenStreetMap; needs a separate owner decision. No OSM-derived coordinate is approved for production or used in destination imports; the comparison policy and attribution requirements are unchanged. |
| Kochi candidates | No new curation. Mattancherry Palace: Hold. Paradesi Synagogue and Hill Palace Museum: retained, not reassessed. Cherai Beach: retained conditionally, not reassessed. |
| `VARIES` | Established policy, not an open decision: `PAID` when a charge exists, including an unknown amount; `VARIES` only when the adult admission amount itself changes according to a documented condition or schedule, with both adult amount fields empty and the variation explained in notes. Child-versus-adult or domestic-versus-foreign pricing alone, unknown amounts, conflicting sources and undocumented differences are not `VARIES`. |
| Phase 8 "on a device" | The MVP criterion means a physical device and stays unchanged; that run belongs with Phase 9. For Prototype Complete, emulator end-to-end validation is acceptable; no physical-device validation is claimed. |
| FR-051 | Remains Must. Its phase mapping now distinguishes Phases 5 and 7 (generation with estimated travel durations only) from Phase 6 (road travel durations). |

**Where the decisions are recorded:** DEVELOPMENT_PLAN (Q-01, Q-02, Q-03 scope note, Q-22, Phases 4, 6, 7, 8 and 9, the Prototype Complete milestone, R-16, R-20); TECHNICAL_DESIGN §B4.5 (`latitude`), §B8.5 (pilot example), §B8.6 (coordinate sources), §A5.2 note on estimator-only routing; ITINERARY_ENGINE §5.3, §10 (L-13) and §11.6; `data/CURATION_GUIDE.md`; README; PRODUCT_REQUIREMENTS FR-041 (prototype form and phases) and FR-051 (phases only; requirement text and priority unchanged); TECHNICAL_DESIGN §B5 (fee statuses), §C1 and §C8.1 (approximate direct distance). The curation templates and records in `data/curation/` are unchanged; Kochi readiness statuses are not re-recorded in the evidence log by this documentation task.

---

## 1. Original project purpose

Kerala Explorer rebuilds a B.Tech final-year project (*Kerala Tour Guide Application*, September 2022 – May 2023) whose source code is lost (PRODUCT_REQUIREMENTS §1.1). The original offered:

- registration and login;
- a travel-preference questionnaire;
- a manually curated destination catalogue;
- a map;
- distance and travel-time calculation;
- multi-destination selection;
- multi-day itinerary generation from preferences and available hours.

The rebuild's stated vision is to turn "a list of places they want to see into a day-by-day plan they can actually follow", favouring "reliable planning over breadth of features" and stating uncertainty instead of hiding it (PRODUCT_REQUIREMENTS §1).

The core user journey is:

1. register or browse as a guest;
2. answer the preference questionnaire;
3. browse, search, filter and map destinations;
4. select up to 20 destinations;
5. generate a multi-day itinerary;
6. view and edit it.

Nothing in the original project or the requirements describes a comprehensive, authoritative tourism information service. The catalogue exists to **make the planner demonstrable on real places**, honestly labelled. It does not exist to be a definitive guide to Kerala attractions.

**Conclusion:** the project's value lies in the end-to-end planning flow and its engineering quality: authentication, the catalogue API, the Android client and the deterministic planner. A small, honest real dataset is enough to demonstrate it.

---

## 2. Current implementation status

Based on README, DEVELOPMENT_PLAN Part A (status rows) and the code present in the repository.

| Area | State | Evidence |
|---|---|---|
| Authentication (backend) | **Implemented:** register, login, refresh with rotation, logout, `GET /users/me`, rate limiting, Argon2id. **Outstanding:** `PATCH /users/me`, password change, account deletion (AC-006), structured request logging, `415` handling, rate limits for those endpoints. | DEVELOPMENT_PLAN Phase 1 Progress row |
| Authentication (Android) | **Implemented and accepted (M2, emulator):** login, registration, encrypted token storage, single-flight refresh. | Phase 3 Status row |
| Destination browsing and search | **Implemented (M3, accepted):** list, folded text search, district and category filters, paging, guest browsing, empty-catalogue state. | Phase 4 Status row |
| Destination details | **Implemented:** explicit unknown and unverified states; fee display corrected for undifferentiated fees. | Phase 4; TECHNICAL_DESIGN §B5 |
| Map | **Implemented (M4, closed on emulator):** MapLibre, OpenFreeMap tiles, clustered markers, summary cards, visible OSM credit. | Phase 4 Status row |
| Preferences | **Implemented** (backend endpoints, questionnaire, settings, "For you"). **Owner acceptance pending.** | Phase 4 Status row |
| Destination selection | **Implemented:** on-device selection of up to 20, cleared at session boundaries. **Owner acceptance pending.** | Phase 4 Status row |
| Itinerary planning engine | **Complete and accepted (M5):** `regret2-lns-1.0` meets the quality targets. Synthetic data only. **Revision `regret2-lns-1.1`** (workload-aware days, ITINERARY_ENGINE §7.8) is implemented and tested offline. Owner acceptance is pending. | Phase 5 Status row; `backend/app/planner/` |
| Travel times | **Fallback estimator only** (straight-line estimates, every leg `ESTIMATED`). | `backend/app/routing/estimator.py` |
| Routing integration (OSRM) | **Not started.** Architecture approved; gated by spikes S1 and S2, which are on hold. | Phase 6 Status row |
| Itinerary API | **Not started.** The `itineraries`, `itinerary_days` and `itinerary_stops` tables and models already exist from the initial schema (`backend/migrations/versions/20261122_1fb36bd5fb6b_initial_schema.py`, `backend/app/db/models/itinerary.py`). | Code inspection |
| Android itinerary flow | **Not started.** | Phase 8 |
| Catalogue importer | **Implemented (Phase 1.4):** dry run, strict mode, reports, warnings. | Phase 2 |
| Real destination data | **None imported.** Curation infrastructure exists. The four Kochi candidates have research records but no destination records. | `data/` |
| Validation | Backend suite 1,097 passed and 2 expected failures (as last recorded); Android 141 unit tests and 52 instrumented tests (as last recorded). Emulator only; no physical-device runs. | Phase 4 Status row; fee-display task |

**Technical achievements already validated:**

- token rotation and reuse handling (AC-005);
- a deterministic planner that meets brute-force and baseline quality targets, with determinism across processes;
- importer validation;
- map attribution;
- accessibility checks on the emulator.

**Dependencies preventing a complete demonstration:**

1. There is no itinerary API (Phase 7).
2. There are no Android itinerary screens (Phase 8).
3. There is no real data (Q-19 data path).
4. Account deletion and profile editing are outstanding (Phase 1).

OSRM routing is **not** required for a working demonstration: the design already makes the estimator the fallback for every leg (`ROUTING_ENABLED=false` by default; AC-029).

---

## 3. Assessment of the existing destination-data requirements

### 3.1 What is in force today (approved)

| Item | Approved position |
|---|---|
| **Q-19** (decided 4 December 2026) | No Google Maps content, and Google Maps is not consulted during curation. |
| **Q-02** (decided 4 December 2026) | One coordinate per destination, representing the **practical public visitor access point**, with traced and permitted provenance. Offsets: explained above 25 m, owner acceptance above 100 m, Hold above 250 m. Building fallback only for compact sites, with owner acceptance. |
| **Q-22** (open; proposed default) | OpenStreetMap is used only for comparison. Wikidata coordinates without a traced, acceptable source are not approved. |
| **A-07** | Category default durations are approved. |
| **A-11** | The record-level `last_verified_on` is approved. |
| Curation guide (`data/CURATION_GUIDE.md`) | Field-level evidence-log rows; readiness statuses; owner-approved reviewed-warning register; dry-run acceptance with checksums. |
| **Q-01** (open) | Proposed default: "40–60 destinations covering all 14 districts". **This is a proposed default, not a decision.** |

### 3.2 What the Kochi pilot showed

Researching four destinations under these rules produced:

- an evidence review;
- an operator verification plan;
- a field protocol;
- contact research;
- correspondence drafts.

The result was **zero importable records**. The binding constraint is the combination of Q-02 (visitor access point plus traced provenance) and Q-22 (untraced Wikidata not approved):

- every candidate needed field GPS or an institutional reply before it could be imported;
- opening hours and fees were obtainable from official public pages in most cases.

At that cost per destination, 40–60 destinations across 14 districts would require dozens of site visits or institutional replies. That is disproportionate to a portfolio reconstruction of a student project.

### 3.3 Whether each data feature is needed for the demonstration

| Question | Assessment |
|---|---|
| All 14 districts populated? | **No.** The district filter works and is testable with three to five districts. Empty districts produce the existing honest "no matching destinations" state. |
| A smaller representative dataset? | **Yes.** Search, filters, "For you", map clustering, selection and both trip styles can all be exercised with 15–20 destinations in a few geographic clusters (§5). |
| 10–20 destinations enough? | **Yes, at the upper end.** Fewer than about 12 makes multi-day `TOURING` and priority trade-offs (more stops than fit) hard to demonstrate. 15–20 is enough. |
| Destination-specific hours and fees essential? | **No.** The app and planner already handle `UNKNOWN` and `UNVERIFIED` hours and `UNKNOWN` fees honestly (only `VERIFIED` hours are enforced, A-06). Opening-hour enforcement is already validated with synthetic data (AC-021, AC-023). Real published hours are **useful** but must not block a record. |
| Can unknowns be represented honestly? | **Yes, already implemented:** `UNKNOWN` and `UNVERIFIED` statuses, empty amounts, notes, "typical for category" durations, and the planner's `VISIT_DURATION_DEFAULTED` and `OUTSIDE_LISTED_HOURS` flags. |
| Kochi as the initial pilot? | **Partly.** See §6. The Kochi cluster is still a good anchor for a trip demonstration. |

---

## 4. Curation requirements: essential, useful, disproportionate

**Essential** means needed for correctness, safety, licensing or meaningful function. **Useful** means it improves quality but should not block the prototype. **Disproportionate** means it is not needed for this project's objectives.

| Requirement | Current source | Classification | Reason |
|---|---|---|---|
| No fabricated values; unknown stays unknown | Guide §1 | **Essential** | Factual honesty |
| No Google Maps content or consultation (Q-19) | Approved | **Essential** | Licensing |
| No coordinate with **known unacceptable** provenance (for example the Bhuvan-derived Mattancherry value) | Guide §5.5 | **Essential** | Licensing |
| Original, neutral descriptions; no copied text or images | Guide §9–§10 | **Essential** | Copyright |
| No images in the initial pilot (Q-04) | Approved | **Essential** (for now) | Copyright |
| Record-level source (`source_name`, `source_url`, `source_retrieved_on`) | Importer and §B8 | **Essential** | Already enforced by the importer |
| Honest status values (`UNKNOWN`, `UNVERIFIED`, `PAID` with empty amounts) | Guide §7–§8 | **Essential** | Shows uncertainty to users |
| Reviewed dry run with zero errors before import | Guide §12.4, §14 | **Essential** | Technical correctness; cheap |
| Visible OSM credit wherever maps or OSM values appear | NFR-024 | **Essential** | Licence attribution |
| A short provenance note per coordinate (source, Wikidata QID, statement reference if any) | Guide §5.5 | **Essential** (in short form) | Licensing traceability |
| OSM distance cross-check (ID and distance) | Guide §5.6 | Useful | Catches gross errors cheaply |
| Offset bands and their explanations | Guide §5.2 | Useful (as information) | Not a gate for the prototype |
| Import review log with checksums | Guide §14 | Useful | Cheap reproducibility |
| Claim-checking each description sentence against a source | Guide §9 | Useful | Keep descriptions short and factual instead |
| Evidence log with one row per field and 27 columns | Guide §15.1 | **Disproportionate** at full depth | One short row per destination per field group is enough (REC-05) |
| Owner-approved reviewed-warning register entry for every nearby pair | Guide §12 | **Disproportionate** as a formal register | The importer warning stays visible regardless; a one-line owner note in the import review log suffices (REC-07) |
| Mandatory practical visitor-**access point** for every destination | Q-02 (approved) | **Disproportionate** for the prototype | A representative point with stated approximation serves map display and straight-line planning (REC-03) |
| Tracing Wikidata coordinates to an original survey source | Q-02, Q-22 | **Disproportionate** beyond the first reference level | Exclude known-bad sources; record what is known (REC-04) |
| Field GPS for every destination | Field protocol | **Disproportionate** | Optional improvement only |
| Mandatory operator or institutional confirmation | Operator plan | **Disproportionate** | Workstream suspended (§7.3) |
| Owner acceptance for every offset over 100 m, and building fallbacks | Q-02 (approved) | **Disproportionate** for the prototype | Replaced by stated approximation (REC-03) |
| 40–60 destinations covering 14 districts | Q-01 proposed default | **Disproportionate** | See §5 |

---

## 5. Recommended initial dataset size and selection criteria

**REC-01 — Answer Q-01: 15–20 destinations, about 16 as the target, in three or four districts forming a plausible trip region.**

This is enough to:

- show list paging and search;
- give at least eight of the 13 categories (meaningful filters and "For you");
- show map clustering and multiple clusters;
- create a selection larger than a short trip can hold (so the planner must leave stops unscheduled and prefer `HIGH` priority);
- show `BASE_CAMP` and `TOURING` trips over two to five days.

Fewer than about 12 weakens the itinerary demonstration. More than about 20 adds curation cost without exercising new behaviour.

**Selection criteria** (for choosing candidates later; this reassessment researches no destinations):

1. **Geography:** two to four clusters that a three-to-five-day trip could link by road, for example a coastal city cluster, a hill cluster and a backwater cluster. Include one or two nearby pairs, so that proximity warnings and same-day grouping are exercised. *(Owner decision, 5 December 2026: the nearby-pair part is not adopted. Nearby attractions are not deliberately included merely to exercise proximity warnings.)*
2. **Category spread:** at least eight categories. At least one destination with several categories.
3. **Data availability:**
   - prefer places with a Wikidata item and coordinate whose references do not point to a known-unacceptable source;
   - prefer places with an official public page (Kerala Tourism, a DTPC, ASI, the Forest Department or the operator) stating identity and, ideally, hours.
4. **Honest variety:** include some records with published hours (`UNVERIFIED`), some with `UNKNOWN` hours, and some with fees in notes, so the app's uncertainty display is visible.
5. **Exclusion:** drop, rather than investigate, any candidate whose only coordinate has known unacceptable provenance, or whose identity is unclear.
6. **No district-coverage target.** Empty districts are acceptable and honest.

---

## 6. Assessment of the four Kochi candidates

Current statuses (approved records; **unchanged by this document**):

| Candidate | Status |
|---|---|
| Mattancherry Palace | Conditionally acceptable |
| Paradesi Synagogue | Conditionally acceptable |
| Hill Palace Museum | Conditionally acceptable |
| Cherai Beach | Hold |

| Candidate | Outstanding evidence | Cost to resolve under current rules | Demonstration value | Recommendation |
|---|---|---|---|---|
| **Mattancherry Palace** | Its only coordinate (Wikidata) is derived from Bhuvan, whose terms prohibit redistribution, so the provenance is **known unacceptable**. The entrance is unknown and the fee unknown. | High: field GPS, an NRSC permission request, or an OSM licensing decision (Q-22). | High (a flagship Kochi site), but replaceable. | **Defer (REC-08).** Revisit only if Q-22 allows OSM-derived points or another permitted coordinate appears. Deferring also removes the need for the Mattancherry–Paradesi warning approval in the first import. |
| **Paradesi Synagogue** | The Wikidata coordinate was imported from English Wikipedia (untraced). Fee unknown. The operator publishes current hours and closures. | Low under REC-04: the coordinate is acceptable with its limitation stated. | Good: a different category, real published hours with closures, and a Saturday closure that exercises the hours display. | **Keep** in the initial set (conditional on REC-03 and REC-04). |
| **Hill Palace Museum** | The Wikidata coordinate has no reference and sits on the main building. The compound gate is unknown. Hours and fee are published by Kerala Tourism (fee without nationality split). | Low under REC-03 and REC-04: a representative point with "approximate; the entrance may differ" in notes. High under current rules: field GPS at the gate. | Good: a museum with published split hours and a `PAID` fee shown in notes. | **Keep** (conditional on REC-03 and REC-04). |
| **Cherai Beach** | An extended beach. The Wikidata coordinate (from Wikipedia) lies just landward of the mapped beach. No access point; no hours or fee source. | Low under REC-03 (a representative point for an extended place, `UNKNOWN` hours and fee). Under current rules it stays Hold. | Moderate: provides `BEACH`, and is a day-trip from Kochi. | **Keep if REC-03 is approved; otherwise keep on Hold** and use a different beach whose coordinate source is cleaner. |

---

## 7. Recommended simplified evidence and licensing policy

The safeguards in §4 marked **Essential** remain unchanged. The following simplifications need owner approval. If approved, they would be recorded by amending DEVELOPMENT_PLAN Q-02 and Q-22 and the curation guide in a later, separate task.

**REC-02 — Prototype scope statement.** The initial catalogue is a demonstration dataset for a portfolio reconstruction, not an authoritative tourism guide. The app keeps showing its existing uncertainty states. The README and the in-app wording should not suggest completeness.

**REC-03 — Representative-point coordinates for the prototype (amends approved Q-02).**

- Each destination's coordinate is a **representative point** for the attraction: the visitor entrance where known, otherwise a point at or on the attraction.
- The access-point requirement, offset bands, owner acceptances and the building-fallback rule become optional quality improvements, not import gates.
- Where the point may not be the entrance, `notes` says so, for example "Map position is approximate; the visitor entrance may differ."
- Extended places (beaches) may use a representative point on or beside the feature.

*Trade-off:* markers can be tens to a few hundred metres from the entrance. For straight-line travel estimates and map display this is immaterial. It matters only for turn-by-turn use, which is out of scope.

**REC-04 — Acceptable coordinate sources for the prototype (proposes answering part of Q-22).**

| Source | Status under the recommendation |
|---|---|
| Wikidata P625 values published under CC0, **unless** the statement's references show a known-unacceptable origin (for example Bhuvan or Google) | Acceptable |
| Wikidata values whose references show they were imported from OpenStreetMap | Treated under the separate OSM decision |
| Wikidata values imported from Wikipedia, or with no reference | Acceptable, with the limitation recorded |
| Field GPS | Acceptable but optional |
| An official dataset with a reuse licence | Acceptable |
| Kerala Tourism page coordinates | Not used without permission (licence unknown) |
| Google sources | Never |

The provenance note records the QID, the statement's reference (or "none"), and the date accessed.

**OpenStreetMap-derived coordinates** remain comparison-only unless the owner separately decides Q-22. That decision needs a reading of the OSMF guidance on substantial extracts and attribution. This document gives no legal opinion.

**REC-05 — Lightweight evidence log.** Keep the existing CSV template (no template change), but require only these columns:

- `evidence_id`, `destination_slug`, `field_name` (field groups: `identity`, `coordinates`, `opening_hours`, `entry_fee_status`, `description_claim`);
- `recorded_value`, `source_type`, `source_organisation`, `source_url`, `accessed_on`, `licence_or_usage_basis`, `limitations_notes`.

All other columns are optional. Expected effort: about five rows per destination.

**REC-06 — Hours and fees.**

- Use official public pages (Kerala Tourism, a DTPC, ASI, the Forest Department, the operator) for `UNVERIFIED` hours and for fee notes.
- Use `UNKNOWN` otherwise.
- Operator confirmation is not required.
- Keep the approved meaning of `VERIFIED` and `last_verified_on` (A-11): whole-record verification. In practice most or all prototype records will stay unverified. Verified-hours enforcement remains demonstrated by the existing synthetic-data tests.

*Alternative for the owner:* define a documented "prototype verification" standard that allows `VERIFIED` hours from official published pages without coordinate verification. This is **not recommended**, because it would weaken an approved definition shown to users.

**REC-07 — Nearby pairs.** Keep the importer warning (unchanged and visible). For an intentional nearby pair, record a one-line owner note in `import_review_log.csv` (`individually_approved_warnings`) instead of a full register entry. The register remains available but optional. *(Owner decision, 5 December 2026: **rejected.** The register and the existing warning policy stay in force.)*

**Unchanged Essential safeguards:**

- no fabrication;
- no Google content;
- no known-unacceptable coordinates;
- original descriptions;
- no images;
- honest uncertainty;
- a zero-error dry run.

---

## 8. Remaining technical development dependencies

| Dependency | Current plan (approved) | Assessment |
|---|---|---|
| **Phase 6 (OSRM)** | Phase 7 depends on Phase 6; Phase 6 is gated by spikes S1 and S2, which are on hold. | OSRM needs Docker, a 534 MB extract, about 2–4 GB of memory for preparation (estimated) and later hosting. It improves accuracy but is not needed for function: the routing design returns `ESTIMATED` legs whenever routing is disabled, and AC-029 already requires generation to succeed that way. |
| **Phase 7 (itinerary API)** | Depends on Phases 5 and 6. | Can be built on the estimator alone. Its tables already exist. The parts that touch routing (`RoutingService.matrix()`) can be a thin estimator-only implementation of the same interface, so Phase 6 later plugs in without API changes. The Q-03 retention question concerns OSM-derived values only, so it does not affect estimator legs. AC-030 (leg reuse on edit) can be tested with a mocked routing service, as the acceptance criterion itself specifies. |
| **Phase 8 (Android itinerary flow)** | Depends on Phases 4 and 7. | Unchanged. It needs the Phase 7 API. "Est." badges and the estimated-legs banner are already specified, so an estimator-only build is honest by design. |
| **Q-19 destination data** | Real data blocked until curated under the guide. | It can proceed in parallel with Phase 7 under REC-01 – REC-07. It is needed before real-data validation and the final demonstration. |
| **Phase 1 outstanding items** | Profile update, password change, account deletion, logging, `415`, rate limits. | Account deletion (AC-006) and profile update are MVP-scope items. They are small and independent; schedule them alongside Phase 7. |
| **Phase 4 acceptance** | Owner acceptance pending for preferences, "For you" and selection. | Needs only an owner decision. Physical-device checks remain deferred. |

**REC-09 — Keep OSRM deferred, and build Phases 7 and 8 on the estimator.** This requires the owner to approve changing Phase 7's dependency from "Phases 5 and 6" to "Phase 5, with the estimator-only routing service; Phase 6 optional later". It also means narrowing Phase 7's acceptance for AC-029 and AC-030 to mocked routing, which is how those criteria are already worded.

*Trade-off:* travel times stay straight-line estimates (R-20: water and ghat roads underestimated). These are labelled in the API and the app as designed. FR-041's road-distance view (`/routes/matrix`, a Should requirement) would show estimates only, or be deferred.

---

## 9. Recommended milestone sequence

Proposed; each milestone still needs owner approval to start (DEVELOPMENT_PLAN rule).

| # | Milestone | Content | Depends on |
|---|---|---|---|
| 1 | **Phase 4 acceptance** | Owner reviews and accepts preferences, "For you" and selection (emulator) | — |
| 2 | **Policy decisions** | Owner decides REC-01 – REC-09; a documentation task then amends DEVELOPMENT_PLAN (Q-01, Q-02, Q-22, Phase 7 dependency) and the curation guide | — |
| 3 | **M6 — Itinerary API, estimator-only** (Phase 7) | Itinerary service; generate, list, get, rename, delete, schedule edit; optimistic locking; today rule; estimator-only `RoutingService`; AC-020 – AC-033 with mocked routing | 2 (dependency change) |
| 4 | **Phase 1 completion items** | `PATCH /users/me`, account deletion (AC-006), password change; can run alongside 3 | — |
| 5 | **Demonstration dataset** | `categories.csv` (approved A-07), about 16 destinations under REC-03 – REC-07, reviewed dry run, import | 2 |
| 6 | **M7 — Android itinerary flow** (Phase 8) | Request form, start-location pin, day view with "Est." badges and banner, day map, editing, list, rename, delete, heuristic notice | 3 |
| 7 | **Real-data validation** | Run journeys J-1 – J-4 on the emulator with the real dataset; planner sanity on real coordinates; populated-list, details and map checks (AC-012, AC-013 with real data) | 5, 6 |
| 8 | **Minimal hardening** | The flaky `TokenAuthenticatorTest` fix, dependency audit, log-redaction check, privacy notice text, README update | 7 |

---

## 10. Explicitly deferred work

The following is recommended for deferral after project completion. The items marked "already deferred" are approved deferrals today; the others are recommendations.

| Item | Status |
|---|---|
| OSRM routing (Phase 6), spikes S1 and S2, Docker | Already on hold; REC-09 keeps it deferred |
| Estimator and buffer calibration (Phase 1.6), Q-03, Q-17, Q-20 | Already deferred |
| Operator verification workstream: correspondence, contact research, operator plan | **Suspended** (owner instruction, 5 December 2026). Files preserved as records: `data/curation/operator_verification_plan.md`; the operator contact research and correspondence drafts are maintained separately as local records and intentionally excluded from the public repository |
| Field GPS collection | Suspended. Protocol preserved: `data/curation/field_verification_protocol.md` |
| Mattancherry Palace | Deferred (REC-08) |
| 14-district coverage; 40–60 destinations | Deferred (REC-01) |
| Destination images; licensed login photograph (Q-04) | Already deferred; placeholders remain |
| Current location (FR-032) | Already deferred; the map pin is used for the start location |
| Offline itinerary copies (FR-066), Accessibility Scanner app run, physical-device validation | Already deferred; physical-device runs remain desirable if a device is available |
| PostgreSQL deployment, hosting (Q-08), Play Store (Q-10) | Already Phase 10; Q-10's proposed default is portfolio-only |
| `VARIES` usage | Definition approved; no prototype record needs it |

---

## 11. Risks and trade-offs

| Risk or trade-off | Effect | Mitigation |
|---|---|---|
| Relaxing Q-02 (REC-03) reverses part of an approved decision | Markers may be offset from entrances | Notes state the approximation. The access-point refinement remains possible later without schema change. |
| Accepting untraced Wikidata coordinates (REC-04) | Residual uncertainty about the original source of some values | Known-unacceptable sources are excluded. Provenance notes are recorded. Values are replaceable by field readings later. The owner accepts this as a risk decision; it is not a legal opinion. |
| Estimator-only travel times (REC-09) | Plans may be optimistic across backwaters and ghat roads (R-20) | "Est." labels, the estimated-legs banner, editable schedules, and the heuristic notice (all specified). OSRM remains a later upgrade. |
| Most hours `UNVERIFIED` | The planner does not enforce hours on real data; the demonstration shows warnings rather than enforcement | Enforcement is proven with synthetic tests (AC-021, AC-023). This is honest and consistent with A-06. |
| Small dataset | The catalogue looks sparse; most districts are empty | REC-02 scope statement; existing empty states. |
| Deferring Mattancherry | Loses a well-known Kochi site | Replace with an easier candidate; revisit after a Q-22 decision. |
| Scope creep returning (R-14) | Delays completion | The completion definition in §12 is the boundary; new curation rigour goes on the deferred list. |
| No physical-device validation | Device-specific defects undiscovered | Run on one device if available; otherwise state "emulator-verified" in the README. |

---

## 12. Proposed definition of project completion

**REC-10 — The project is complete when all of the following hold.** This is proposed; it does not change the approved statement that "the MVP is complete at the end of Phase 8".

*(Owner decision, 5 December 2026: approved as a separate **Prototype Complete** milestone, not as "project completion" and not as a replacement for the MVP definition. The governing wording is in DEVELOPMENT_PLAN Part A, "Prototype Complete milestone".)*

1. **Accounts:** register, login, refresh, logout, profile view and update, and account deletion work against the local backend (AC-001 – AC-006).
2. **Catalogue:** about 16 real destinations (REC-01), imported through a zero-error reviewed dry run, each with:
   - a recorded source;
   - an original description;
   - a coordinate from an acceptable source (REC-04), with its approximation noted where relevant;
   - honest hours and fee statuses;
   - no Google content and no images.
3. **Discovery:** the list, search, filters, "For you", details with unknown and unverified states, and the clustered map with the OSM credit all work with the real data.
4. **Planning:** a signed-in user selects destinations, generates a two-to-five-day itinerary (`BASE_CAMP` and `TOURING`), sees labelled estimated travel times and any unscheduled stops with reasons, edits it (reorder, move, remove, change duration and day window), and can rename and delete it. Results are deterministic, and the plan is never called "optimal".
5. **Quality:** the backend and Android automated suites pass; the planner quality and determinism tests pass; journeys J-1 – J-4 are demonstrated on the emulator (or a device, if available) and recorded.
6. **Documentation:** the README states what is implemented, what is estimated (travel times), what is deferred (OSRM, operator and field verification, images), and that the catalogue is a demonstration dataset.

Hosting, Play Store release, OSRM and wider data coverage are post-completion work.

---

## Appendix — Recommendations requiring owner decision

*All decided on 5 December 2026; outcomes in [Owner decisions](#owner-decisions-5-december-2026).*

| ID | Recommendation | Affects (when approved) |
|---|---|---|
| REC-01 | 15–20 destinations (target about 16) in three or four districts; no 14-district target | DEVELOPMENT_PLAN Q-01 |
| REC-02 | Demonstration-dataset scope statement | README (later), in-app wording if needed |
| REC-03 | Representative-point coordinates for the prototype; the access point becomes optional | DEVELOPMENT_PLAN Q-02; curation guide §5 |
| REC-04 | Wikidata coordinates acceptable unless references show a known-unacceptable source; OSM still comparison-only | DEVELOPMENT_PLAN Q-22; curation guide §5.5 |
| REC-05 | Lightweight evidence log (required subset of the existing columns) | Curation guide §15.1 |
| REC-06 | Official public pages suffice for `UNVERIFIED` hours and fee notes; operator confirmation not required; `VERIFIED` meaning unchanged | Curation guide §6–§8 |
| REC-07 | Nearby pairs: a one-line owner note in the import review log instead of a register entry | Curation guide §12 |
| REC-08 | Defer Mattancherry Palace; keep Paradesi, Hill Palace and (with REC-03) Cherai | Kochi records |
| REC-09 | Build the itinerary API and Android flow on the estimator; OSRM stays deferred | DEVELOPMENT_PLAN Phases 6–7 dependency |
| REC-10 | Proposed definition of project completion | DEVELOPMENT_PLAN Part A |
