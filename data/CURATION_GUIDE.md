# Kerala Explorer — Destination Curation Guide

| Item | Value |
|---|---|
| Purpose | How to research, record, review and import destination data for the Kerala Explorer catalogue |
| Applies to | Every destination record in `data/destinations.csv` and `data/destination_opening_hours.csv`, and every known weekly closure in `data/destination_known_closures.csv` |
| Policy sources | DEVELOPMENT_PLAN Q-01, Q-02, Q-04, Q-19, Q-22, A-07, A-11; TECHNICAL_DESIGN §B4.4, §B4.5, §B4.7a, §B5, §B6, §B8, §B11; ITINERARY_ENGINE §7.9; owner decisions of 5 December 2026 in `docs/PROJECT_SCOPE_REASSESSMENT.md` |
| Status | First edition, 2026-12-05; revised 2026-12-05 with the owner's policy decisions (coordinate bands, building-point fallback, nearby-pair approvals, operational rules), and again with the approved `VARIES` definition and the Kochi operator and field plans (`data/curation/operator_verification_plan.md`, `data/curation/field_verification_protocol.md`). Revised 2026-12-05 for the **prototype curation policy** (owner decisions REC-01 – REC-08): prototype catalogue scope (Section 3.4), Kochi candidate decisions (Section 4.1), representative coordinates and Wikidata provenance (Section 5.8), official public sources without operator confirmation (Sections 6.5, 7.1, 8.1), and the minimum evidence set (Section 15.4). The operator and field plans are kept as historical records; that workstream is suspended. No destination has been curated or imported under this guide yet. Revised 2026-12-09 with owner-approved amendments: the derived import coordinate (Section 5.7.1), with the `import_coordinates` field name and the `DERIVED` evidence role (Section 15.1); Sections 4.1 and 5.3 updated for the 2026-12-09 reassessments and owner screening decisions for Paradesi Synagogue and Hill Palace Museum (both CONDITIONAL). The 2026-12-09 working-set screening decisions are recorded in the evidence log (EV-0057 – EV-0063); they are screening decisions, not readiness statuses. Revised 2026-12-09/10: Cherai Beach's owner screening decision clarified in Section 4.1 (PASS for the working research set; formal Hold unchanged, EV-0063); Section 15.1 clarified to cover owner screening decisions and `recorded_at` corrections, including audit clarifications; timezone conventions for `recorded_at` and `accessed_on` documented in Section 15. EV-0120 records the clarification of the EV-0014 in-place edit and its distinction from the original row creation. Revised 2026-12-10 (Stage 2.1 close-out): Section 4.1 updated for Hill Palace Museum's owner screening decision, CONDITIONAL to PASS for identity-and-coordinate screening (EV-0174, based on the explicit official district statement EV-0141); the prototype coordinate limitation (EV-0036) and the formal readiness status (Conditionally acceptable) are unchanged. Revised 2026-12-11 (final catalogue preparation): Section 3.4 records the final 11-destination prototype catalogue and its limitations, including no Kottayam destination; the three importer files and reviewed-warning entry RW-001 were prepared, and nothing had been imported at that stage. Revised 2026-12-13 (catalogue import): the 11-destination prototype catalogue was imported into `backend/dev.db` after two dry runs, recorded in `data/curation/import_review_log.csv` (IMP-2026-001 – IMP-2026-003): 13 categories, 11 destinations, 14 destination–category links and 30 opening-hours rows. Post-import integrity and foreign-key checks passed, and the existing user, refresh-token and rate-limit data was unchanged. The approved `HOURS_UNVERIFIED_NO_PERIODS` warning for Eravikulam National Park (RW-001, corrected by RW-002) still applies. The catalogue remains a prototype with the limitations recorded in Section 3.4; every record is Conditionally acceptable and none is Verified. Revised 2026-12-22 (Phase 4 statewide expansion, owner decisions): Section 3.4 records the statewide amendment (33 destinations in 13 districts and 11 categories; Kottayam has none) and new Section 3.5 the places-of-worship rule, which is not retroactive. The 22 new Conditionally acceptable records and 7 Ponmudi opening-hours rows were appended to the importer files, and EV-0271 – EV-0592 to the evidence log; EV-0593 records the owner's resolution of Q-P4F-01. A fresh scratch-database dry run of the 33-destination batch passed with 0 errors and only the approved RW-002 warning (IMP-2026-004). The same day the batch was imported into `backend/dev.db` after a snapshot dry-run gate (IMP-2026-005): 22 destinations, 25 destination–category links and 7 opening-hours rows inserted; the 11 existing destinations and 13 categories unchanged; nothing updated, removed or deactivated. The catalogue now has 13 categories, 33 destinations, 39 destination–category links and 37 opening-hours rows. Post-import integrity and foreign-key checks passed, and the existing user, refresh-token, rate-limit and itinerary data was unchanged. The approved RW-002 warning still applies; every record remains Conditionally acceptable with the prototype limitations of Section 3.4, and none is Verified. Section 5.8.2 is unchanged: the KERI coordinate for Bhoothathankettu Dam is comparison-only evidence (EV-0393). Revised 2026-12-23 (Planner 1.2, owner-approved): known weekly closures. The new optional importer file `data/destination_known_closures.csv` (Sections 2.1, 7.3, 14), the evidence requirements (Section 7.3.1) and the importer's read-only use of the evidence log to check cited IDs (Section 2.2) are documented. The first two closures, Monday for Hill Palace Museum (EV-0144, EV-0146) and for Krishnapuram Palace Museum (EV-0156, EV-0158), were added to the canonical data; on 2026-12-23 they were imported into `backend/dev.db` after migration `b3e9f2a71c58` and a snapshot dry-run gate (owner-approved). The import added exactly these two closure rows; apart from the two palaces' `updated_at`, no catalogue value changed, the only warning was the approved RW-002, and the existing user, refresh-token, rate-limit and itinerary data was unchanged. This import is recorded in `data/curation/import_review_log.csv` as IMP-2026-006. No hours status changed, no record is Verified, and Eravikulam National Park has no known closure. |

If this guide and the project documents disagree, the project documents win. Report the difference to the project owner; do not resolve it yourself.

**Two standards.** The initial catalogue is a small, curated **prototype dataset** that demonstrates the application (DEVELOPMENT_PLAN Q-01). It is not an authoritative tourism guide, a comprehensive directory or a commercial tourism service.

- The **production-quality standard** is the full policy in this guide: an entrance-level access coordinate with traced, permitted provenance, and the review bands and owner acceptances of Sections 5.1–5.7.
- The **prototype policy** relaxes only what the owner approved on 5 December 2026: representative coordinates and untraced Wikidata provenance (Section 5.8), and a minimum evidence set (Section 15.4).
- Everything else applies to both, unchanged. That includes no Google Maps, nothing fabricated, unknown stays unknown, original descriptions, no images, the meanings of `VERIFIED` and `last_verified_on`, the reviewed-warnings register and a zero-error reviewed dry run.
- A record that relies on any part of the prototype policy is never Verified.

---

## Contents

1. Curation principles
2. Files and roles
3. Destination identity and selection
4. Readiness statuses
5. Coordinates
6. Sources and licensing
7. Opening hours
8. Entry fees
9. Descriptions
10. Images
11. Visit durations
12. Proximity and duplicate warnings
13. Verification date and import readiness
14. Import workflow
15. Record templates (column reference)

---

## 1. Curation principles

1. **Every value has evidence.** Each value entered in a destination file is supported by a row in `data/curation/evidence_log.csv` naming its source. Under the prototype policy one row may cover a whole field group, for example the identity row covering name, district and categories (Section 15.4).
2. **Unknown stays unknown.** If no acceptable source states a value, leave it empty or use the explicit unknown status (`UNKNOWN`). Never guess, estimate into a data column, or fill a gap with a "typical" value.
3. **Nothing is fabricated.** No invented coordinates, opening hours, fees, durations, names or claims. A search-engine snippet is not evidence; open and read the source page itself.
4. **Unverified is labelled as unverified.** A cited source does not make a value verified. Verification is a separate, recorded step (Section 13).
5. **Descriptions are original, neutral and accurate.** No copied or closely paraphrased text, no promotional language, no unsupported claims (Section 9).
6. **No Google Maps.** Google Maps and Google Maps Platform are not consulted or used at any stage of curation (Section 6.1).
7. **No images in the initial pilot** (Section 10).
8. **Conflicts are recorded, not hidden.** When sources disagree or are outdated, log every version and explain the choice in the evidence log and, where it matters to visitors, in `notes`.

---

## 2. Files and roles

### 2.1 Importer input files

The importer (`app.cli.import_catalogue`) reads **three named files and one optional file** from the data directory, and nothing else apart from the evidence-log check described in Section 2.2:

| File | Content |
|---|---|
| `data/categories.csv` | The 13 categories and their default visit durations |
| `data/destinations.csv` | One row per destination |
| `data/destination_opening_hours.csv` | Opening periods per destination and weekday |
| `data/destination_known_closures.csv` | Optional (Planner 1.2): known weekly closing days per destination, with their evidence IDs (Section 7.3) |

Column rules: TECHNICAL_DESIGN §B8.1–§B8.3. These files are created in a later step; this guide does not create them.

### 2.2 Curation records (not importer input)

| File | Purpose |
|---|---|
| `data/CURATION_GUIDE.md` | This guide |
| `data/curation/evidence_log.csv` | Field-level evidence and provenance for every value, plus record-level review decisions |
| `data/curation/reviewed_warnings.csv` | Owner-reviewed importer warnings (for example two distinct attractions closer than 200 m) |
| `data/curation/import_review_log.csv` | One row per reviewed dry run and the import that follows it |

These records are for people. The importer never opens them, with one exception: when `data/destination_known_closures.csv` cites evidence IDs, the importer reads `data/curation/evidence_log.csv`, read-only, to check that each cited ID exists and qualifies (Section 7.3.1). It reads only the columns `evidence_id`, `destination_slug`, `field_name`, `evidence_role` and `source_type`. Nothing written in these records can change, suppress or approve anything else in an import. They are not importer input files and must never be passed to the importer.

### 2.3 Roles

- **Curator:** researches sources, fills the evidence log, prepares the destination files, writes descriptions, runs dry runs and records reviews.
- **Project owner:** gives the explicit approvals this guide calls for (under the production-quality standard: coordinate offsets over 100 m and building-point fallbacks; for every record: retaining nearby attractions as separate candidates, reviewed-warning exceptions, individually approved warnings, licensing decisions, category-default changes, fee-status definitions, each import). Prototype representative points (Section 5.8) need no individual owner acceptance.

Refer to people in the records by a short reference such as a role or an agreed set of initials. Do not store private contact details.

---

## 3. Destination identity and selection

### 3.1 Acceptance criteria

A candidate becomes a destination only if all of these hold:

1. **A specific place**, not a whole area or region. "Munnar" is an area; a named viewpoint, park or museum in Munnar can be a destination (DEVELOPMENT_PLAN Q-02).
2. **In Kerala**, in exactly one of the 14 districts, confirmed by an official source.
3. **Open to the public as a visitor attraction**, with no evidence that it is permanently closed.
4. **Identity established**: an official source (for example Kerala Tourism, a District Tourism Promotion Council, the Archaeological Survey of India, the Kerala Forest Department, or the managing body's own site) names it, and an independent identifier confirms it is the same place (for example a Wikidata item, recorded by its Q-number).
5. **Fits at least one category** (Section 11.1), with evidence for each category assigned. Do not add a category without evidence (for example, a beach is not also `BACKWATER` unless a source shows a backwater experience at that place).
6. **No identity conflict** with an existing record (Section 3.3).

The 2022 dataset collected with Google and Google Maps is not a source. At most it is a checklist of names to research independently (TECHNICAL_DESIGN §B8.6).

### 3.2 Identity fields

| Column | Rule |
|---|---|
| `slug` | Lower-case ASCII words joined by hyphens (`^[a-z0-9]+(-[a-z0-9]+)*$`, ≤ 100). It is the permanent import identity: never reuse or rename a slug casually; a rename appears to the importer as a new destination plus a missing one. |
| `name` | The official or most widely used official name, ≤ 150 characters. Malayalam and other scripts are allowed. |
| `district` | One of the 14 upper-case codes (TECHNICAL_DESIGN §B4.5), from an official source. |
| `category_codes` | 1–5 codes separated by `\|`; the **first** is the primary category, which drives the default duration and marker icon. |

Record the identity evidence in the evidence log with `field_name = identity` (official source and independent identifier) and one row each for `district` and `category_codes`. Under the prototype policy, district and categories may be recorded in the identity row, with the supporting source named (Section 15.4).

### 3.3 Duplicates and closely located attractions

- **Same attraction twice** (a second name, a renamed slug, a sub-feature recorded separately, an entrance recorded as its own place): keep one record and correct the data. Never keep a duplicate as an exception.
- **Two distinct attractions close together** (for example a palace and a place of worship next to each other): both may be kept, but only through the reviewed-exception procedure in Section 12. The importer's warning stays visible.

### 3.4 Prototype catalogue scope (DEVELOPMENT_PLAN Q-01)

The initial catalogue is a small, curated prototype dataset intended to demonstrate the application's functionality. It is not an authoritative tourism guide, a comprehensive directory or a commercial tourism service. Do not describe it as complete, in records or elsewhere.

| Item | Rule |
|---|---|
| Size | About 16 destinations. Amended 2026-12-22: 33 destinations; see the statewide amendment below. |
| Geography | 3–4 geographically connected districts forming a plausible travel region: clusters that a three-to-five-day road trip could link. There is no district-coverage target; other districts stay empty. Amended 2026-12-22: 13 of the 14 districts; see the statewide amendment below. |
| Categories | At least 8 of the 13 categories (Section 11.1); at least one destination with several evidenced categories is useful. |
| Nearby attractions | Do **not** deliberately include nearby attractions merely to exercise proximity warnings. A nearby pair that arises naturally follows Section 12 unchanged. |

**Final prototype catalogue (owner decisions, 2026-12-11).** 11 Conditionally acceptable destinations in three districts (Ernakulam 2, Idukki 4, Alappuzha 5), covering 8 primary categories. Kottayam has no destination: Aruvikkuzhi Waterfalls is excluded because no official source explicitly states its district (EV-0197), and Illickal Kallu because no approved category fits defensibly (EV-0216). Cherai Beach is excluded because its district is unresolved and its formal Hold remains (EV-0194, EV-0198). The catalogue is smaller than the size above, and the owner relaxed the per-district target for this prototype. These are catalogue limitations; they are not to be filled with unsupported evidence.

**Statewide amendment (owner decisions, 2026-12-22).** 22 further Conditionally acceptable destinations were accepted, giving 33 destinations in 13 districts and 11 categories; Kottayam has none. All 22 rely on the prototype policy: UNTRACEABLE Wikidata representative points with `access_confidence` UNKNOWN, plausible at kilometre scale only; none is Verified. Hill items (Ponmudi, Paithalmala, Ranipuram) are accepted as destinations with the point not established as a summit, gate or trailhead; Malampuzha Garden and Dam is one combined record. Napier Museum remains on Hold.

When choosing candidates (this guide selects none):

1. Prefer places with a Wikidata item and coordinate whose references do not point to a known prohibited or unacceptable origin (Section 5.8.2).
2. Prefer places with an official public page stating identity and, ideally, hours.
3. Aim for honest variety, so the app's uncertainty display is visible. For example, include some records with published hours (`UNVERIFIED`), some with `UNKNOWN` hours, and some with fees in `notes`.
4. Drop, rather than investigate, a candidate whose only coordinate has known prohibited or unacceptable provenance, or whose identity is unclear.

### 3.5 Places of worship

**Places of worship (owner decision, 2026-12-22).** A new candidate whose main identity is an active place of worship enters the catalogue only when an official statement by the managing body (or another official body) sets out visitor access: who may enter, which areas are open to visitors and any material conditions. Without it the candidate is Hold. The rule is not retroactive: existing records are not invalidated by it.

---

## 4. Readiness statuses

Every candidate has exactly one readiness status, recorded in the evidence log as a row with `field_name = record_status` and the status in `recorded_value`. Readiness status is a curation label; it is not a column in the destination files.

A `record_status` row is a **curator assessment, not external evidence**. Record it with `source_type = CURATOR_ASSESSMENT` and `evidence_role = ASSESSMENT`, leave `source_url` empty, and list in `limitations_notes` the evidence-log IDs the assessment rests on. Never present an assessment as a statement by an official source or operator, and never cite a `record_status` row as evidence for a field value. The same applies to `record_review` rows (Section 13.1).

| Status | Meaning | May be imported? |
|---|---|---|
| **Verified** | A whole-record review has verified every essential field: identity, district and categories, the access coordinate with permitted provenance, opening hours and fee status (Section 13). `last_verified_on` is set to the review date. | Yes, after a reviewed dry run (Section 14). |
| **Conditionally acceptable** | Identity is established and the record can be completed honestly, but one or more essential fields are unverified or unknown. Unknowns are stated explicitly and `last_verified_on` stays empty. | Only when every condition in Section 13.3 is met. |
| **Hold** | Something essential cannot be resolved, or the owner has deferred the candidate. Examples: identity doubtful; a licensing question that blocks a needed value; an owner deferral (Section 4.1). Coordinate grounds depend on the standard. Under the production-quality standard: no defensible visitor-access point, an offset over 250 m, or an extended attraction without a defensible access point. Under the prototype policy: no defensible representative point from an acceptable source (Section 5.8). | **Never.** A Hold record does not appear in `destinations.csv` at all. |

A status may move in either direction as evidence changes. Record each change as a new evidence-log row; do not edit history away.

A Conditionally acceptable record is not automatically import-ready. Under the production-quality standard, a record whose coordinate provenance is still untraced keeps its status but cannot be imported until that is resolved (Section 5.5). Under the prototype policy, an untraced Wikidata coordinate may be acceptable on the conditions of Section 5.8.2. Either way, the conditions of Section 13.3 must all be met.

A record that relies on any part of the prototype policy (Section 5.8) is at most **Conditionally acceptable**. It is never Verified, because a Verified record needs an access coordinate with permitted provenance.

### 4.1 Kochi pilot candidates (owner decisions, 2026-12-05)

Evidence: `data/curation/kochi_pilot_evidence_review.md` (a dated research record, kept unchanged). The owner decided:

| Candidate | Decision | Readiness status |
|---|---|---|
| Mattancherry Palace | **Hold:** deferred from the prototype catalogue. Its only coordinate (Wikidata) is derived from ISRO Bhuvan, which is known unacceptable provenance. Revisit only if a permitted coordinate becomes available. | Hold (owner decision) |
| Paradesi Synagogue | Retained as a candidate, subject to the prototype evidence and coordinate policy (Sections 5.8, 15.4). | Unchanged: Conditionally acceptable. Reassessed under Section 5.8 on 2026-12-09 (EV-0033, EV-0034). Owner screening decision 2026-12-09: CONDITIONAL; the coordinate is an approximate representative location only, not the entrance or the synagogue building (EV-0057). |
| Hill Palace Museum | Retained, subject to a defensible representative coordinate (Section 5.8.1). | Unchanged: Conditionally acceptable (formal readiness status). Reassessed under Section 5.8 on 2026-12-09 (EV-0035, EV-0036). Owner screening decision 2026-12-09: CONDITIONAL, official district evidence insufficient (EV-0058); changed in Stage 2.1 to PASS for identity-and-coordinate screening, because the Kerala State Archaeology Department explicitly states District: Ernakulam (EV-0141; decision EV-0174). The coordinate remains a prototype representative point on the palace building, not the compound gate, with untraceable provenance (EV-0036); no production coordinate verification is claimed. That PASS is a screening decision, not a readiness or complete-record status; the formal status changes only by a `record_status` row after owner review. |
| Cherai Beach | Retained conditionally: only if a defensible representative coordinate can be established under Section 5.8. | Unchanged: Hold (formal readiness status). Reassessed under Section 5.8 on 2026-12-09 (EV-0043 – EV-0045). Owner screening decision 2026-12-09: PASS for inclusion in the working research set (EV-0063). That PASS is a screening decision, not a readiness or complete-record status; the Hold stays until changed by a `record_status` row after owner review. |

Rules for these decisions:

- No status changes automatically.
- No evidence is to be assumed.
- No destination record is created by these decisions.
- When curation resumes, record each decision and each reassessment as a new `record_status` row (Section 4).

---

## 5. Coordinates

Sections 5.1–5.7 are the **production-quality standard** (DEVELOPMENT_PLAN Q-02 as decided on 4 December 2026). It remains the target for every destination.

Section 5.8 is the **prototype policy** (Q-02 as amended on 5 December 2026, REC-03 and REC-04 together):

- It applies to records in the prototype catalogue (Section 3.4).
- Where it differs from Sections 5.1–5.7, it decides whether a prototype record's coordinate may be imported.
- It never makes a coordinate Verified.

Sections 5.4 (three qualities), 5.6 (OpenStreetMap) and 5.7 (format) apply under both.

### 5.1 What the point represents

Each destination has **one** coordinate: the **practical public visitor access point**, never a geometric centroid (DEVELOPMENT_PLAN Q-02).

| Attraction type | Point to record |
|---|---|
| Museum, monument, fort, palace, place of worship, other compact bounded site | Main public entrance or ticket counter |
| Large compound (palace complex with grounds, campus, large park) | The compound's public gate used by visitors |
| Beach, waterfall, lake shore, viewpoint area and other extended places | The main public access (for example the principal road-end access or the main path start) |
| Several entrances | The main public entrance used by most visitors; mention others in `notes` if useful |
| Entrance differs from the mapped feature | The entrance, not the feature |

### 5.2 Offsets and confidence bands

The **offset** is the distance between the coordinate you intend to store and the best-evidenced location of the practical visitor access point (for example a field reading at the gate, or an independent cross-check).

| Band | Offset | Required action |
|---|---|---|
| A | Up to 25 m | None beyond normal evidence. |
| B | Over 25 m, up to 100 m | Written explanation in the evidence log. |
| C | Over 100 m, up to 250 m; expected primarily for large compounds | Written explanation **and** explicit owner acceptance, recorded in the evidence log (`owner_acceptance_ref`). |
| — | Over 250 m, or an extended attraction with no defensible access point | **Hold.** |

Rules:

- The bands are **review triggers, not import permissions**. Meeting a band never approves a coordinate. A Band A point is still not importable if its provenance is untraced or impermissible.
- **Above 25 m** needs a written explanation of why the stored point differs from the access point.
- **Above 100 m** needs explicit owner acceptance in addition to the explanation.
- **100–250 m for an attraction that is not a large compound** is not automatically Hold, but it needs a particularly strong justification (why no closer defensible point is available and why the stored point still leads visitors to the entrance) and explicit owner acceptance. Without both, treat it as Hold.
- **Above 250 m is Hold.**
- **Never classify a record as Verified solely because its offset meets a distance threshold.** Verification also needs permitted provenance, a confirmed access point and the rest of Section 13.1.

Record the band in the evidence log (`confidence_band`).

### 5.3 Building-point fallback

When the entrance cannot yet be located, a point on the building may be used only if **all** of these hold:

- the attraction is **compact** (a single building or small bounded site);
- the owner explicitly accepts the fallback for that record, recorded in the evidence log;
- the record is **never** labelled Verified while the fallback is in use.

A building-point fallback is **never** used for beaches, large compounds or other extended places (DEVELOPMENT_PLAN Q-02). Those need a defensible access point or they stay on Hold.

**Hill Palace Museum (Kochi pilot).** The existing point on the Hill Palace building is **not accepted** as its visitor-access point. The site is a large palace compound, so the building-point fallback is not available; its actual public gate or access point is still to be established (evidence: `data/curation/kochi_pilot_evidence_review.md`). This remains true under the production-quality standard.

Under the prototype policy, a point on the building may serve as a representative point if it meets Section 5.8. It could never be presented as the visitor entrance. It was assessed under Section 5.8 on 2026-12-09 (EV-0036): the point lies on the palace building inside the compound and is acceptable for prototype purposes as a representative point (`ON_ATTRACTION_FALLBACK`), not as the visitor entrance. The owner's screening decision is CONDITIONAL because official district evidence is insufficient (EV-0058). The record's readiness status is unchanged (Section 4.1).

### 5.4 Three separate qualities

Record each separately in the evidence log; one does not imply another.

| Quality | Column | What to record |
|---|---|---|
| Numeric precision | `coordinate_precision` | Decimal places given by the source and the resolution they imply (for example "4 dp, about 11 m" or "whole arc-seconds, about 30 m"). Stored digits do not indicate accuracy (TECHNICAL_DESIGN §B4.5). |
| Source reliability | `source_reliability` | `HIGH`, `MEDIUM` or `LOW`, with the reason in `limitations_notes`. |
| Visitor-access confidence | `access_confidence` | One of the values in Section 15.1: whether the point is a confirmed access point, a probable one, a building fallback, or only on the feature. |

### 5.5 Provenance

For every coordinate the evidence log records:

1. the exact value (`recorded_value`, as `latitude,longitude`) and where it was taken from (`source_url`);
2. **who made the statement** (`statement_by`), not only the platform that publishes it;
3. for Wikidata, the references on the P625 (coordinate location) statement (`underlying_references`);
4. the underlying source and its usage or licensing basis, where it can be found (`underlying_source`, `licence_or_usage_basis`);
5. why the value is permissible for this use (`licence_or_usage_basis`, `limitations_notes`);
6. an independent cross-check (`cross_check_reference`);
7. the provenance decision (`provenance_status`: `PERMITTED`, `UNTRACEABLE`, `NOT_PERMITTED` or `PENDING`).

**Under the production-quality standard, only a `PERMITTED` coordinate may be imported.** A prototype record may also use an `UNTRACEABLE` Wikidata coordinate on the conditions of Section 5.8.2; nothing else is relaxed. Acceptable origins (TECHNICAL_DESIGN §B8.6):

- the curator's own field GPS reading at the access point;
- an official dataset whose licence permits reuse;
- a Wikidata statement whose references trace to such a source.

**Wikidata (production-quality standard).** Wikidata publishes its data under CC0, but CC0 publication does not establish where the coordinate came from or whether that origin may be reused. A Wikidata coordinate with no traceable, acceptable underlying source is `UNTRACEABLE` and is not approved under this standard (for the prototype, see Section 5.8.2). A Wikidata coordinate whose references show it was imported from OpenStreetMap, Wikipedia or another source with unclear terms is not approved either; it falls under the open licensing question DEVELOPMENT_PLAN Q-22.

**When provenance cannot be established** under the production-quality standard, obtain a field GPS reading at the access point or another defensible permitted source. Until then the coordinate stays unapproved for that standard. Field GPS is not required for the prototype; the field-verification workstream is suspended.

### 5.6 OpenStreetMap

**DEVELOPMENT_PLAN Q-22 is open for OpenStreetMap and requires a separate owner decision.** Until then no OSM-derived coordinate is approved for production or used in any destination import, under either standard.

OpenStreetMap (OSM) is a **comparison source and a lead for field checks only** (DEVELOPMENT_PLAN Q-22):

- Record a comparison by **OSM object type and identifier and the distance** to your point (for example `way 123456789, 42 m`), in `cross_check_reference`. Do not write OSM coordinates into any record.
- Never copy an OSM coordinate into `destinations.csv`. That requires the owner's explicit approval following a licensing review; no such approval exists.
- An OSM object may tell you where to take a field reading. Record it as a lead (`evidence_role = LEAD`).

### 5.7 Format checks

The importer accepts latitude 8.0–13.0 and longitude 74.5–77.6 (Kerala sanity box) with at most 6 decimal places (TECHNICAL_DESIGN §B6, §B8.1). Do not add or remove digits to make a value look more or less precise than its source. The only permitted change of digits is the derived import coordinate below; it never alters the source row.

#### 5.7.1 Derived import coordinate (owner decision, 2026-12-09)

Applies when a source coordinate has **more than 6 decimal places** on either axis. It does not widen the importer's or the database's precision.

1. **The source row is never altered.** The original `coordinates` evidence row keeps the source value exactly as the source gives it, with all its digits.
2. **Record a separate derived row** when the record is prepared for import (Section 14), not during screening. Its value is the one used in `destinations.csv`.
3. **Rule.** Apply Python `Decimal` rounding with `ROUND_HALF_EVEN` to each axis independently, to 6 decimal places, starting from the exact source string (never from a float): `Decimal(source_axis_string).quantize(Decimal("0.000001"), rounding=ROUND_HALF_EVEN)`. Do not pad, truncate or otherwise adjust.
4. **The derived row** (Section 15.1):
   - `field_name = import_coordinates`;
   - `evidence_role = DERIVED`;
   - `source_type = CURATOR_ASSESSMENT`;
   - `source_url` empty;
   - `recorded_value`: the derived `latitude,longitude`;
   - `underlying_source`: the evidence ID of the source row (for example `EV-0034`); also cite it in `limitations_notes`;
   - `provenance_status` and `access_confidence`: the source row's values, unchanged (rounding changes neither);
   - `limitations_notes`: the rule applied, the source value, and the **maximum displacement** introduced by the rounding, in metres.
5. **Displacement.** Record the displacement between the source and derived points in metres, using `dy = Δlatitude × 111 320` and `dx = Δlongitude × 111 320 × cos(latitude)`, displacement `= √(dx² + dy²)`, stated to 0.001 m. By construction each axis moves by at most 0.0000005°, so the displacement never exceeds about 0.08 m.
6. A value with 6 or fewer decimal places needs no derived row; `destinations.csv` uses the source value exactly.
7. A derived row is a transformation, not new evidence. It never improves a coordinate's provenance, precision or verification status.

### 5.8 Prototype policy: representative coordinates and Wikidata provenance

Approved by the owner on 2026-12-05 (DEVELOPMENT_PLAN Q-02 as amended; PROJECT_SCOPE_REASSESSMENT REC-03 and REC-04, decided together). It applies only to prototype-catalogue records.

#### 5.8.1 Representative point

1. **Prefer the visitor entrance** when it is reliably available from an acceptable source (Section 5.8.2). An entrance seen only in OpenStreetMap cannot be copied (Section 5.6).
2. **Otherwise, use a defensible point at or within the attraction.**
   - For a building or compound: a point on the building or inside the grounds.
   - For a beach or other extended place: a point on the feature or at its edge.
   - The curator does not compute centroids or adjust a source's value.
3. **Defensible** means all of these hold:
   - The value comes from an acceptable source (Section 5.8.2).
   - The curator has assessed whether it plausibly represents the attraction. The curator compares it with at least one independent reference — an OpenStreetMap object, recorded by identifier and distance only (Section 5.6), or an official description or map of the location. The result goes in `cross_check_reference`.
   - No acceptable source places the attraction materially elsewhere. A conflict is logged and explained (Section 1, principle 8). If it is unresolved, the record is Hold.

   If no defensible point exists, the record is **Hold**.
4. **Never present a representative point as a verified visitor entrance.**
   - Unless the entrance is confirmed by evidence, `notes` states: "Map position is approximate; the visitor entrance may differ."
   - No field (`name`, `location_text`, `description`, `notes`) calls the point the entrance.
5. **Record the existing qualities** (Section 5.4):
   - `coordinate_precision` and `source_reliability`.
   - `access_confidence`:
     - `ACCESS_POINT_CONFIRMED` only when evidence confirms the entrance;
     - `ACCESS_POINT_PROBABLE` when evidence indicates, without confirming, that the point is the entrance;
     - `ON_ATTRACTION_FALLBACK` for a point on the building or within the grounds;
     - `FEATURE_ONLY` for a point on an extended feature.
   - Where the entrance's location is known (for example from an OpenStreetMap comparison), record `offset_to_access_point_m` and `confidence_band` as information.
6. **Not import gates for prototype records:**
   - the offset bands B and C;
   - owner acceptance of offsets over 100 m;
   - the building-point restriction for large compounds and extended places (Section 5.3).

   They are recorded quality information. A known offset over 250 m from the entrance is stated in `notes` and in `limitations_notes`.
7. **Never Verified.** A record relying on this section is never Verified and never receives `last_verified_on` (Section 13.1).

#### 5.8.2 Acceptable coordinate sources for the prototype

| Source | Prototype use | `provenance_status` |
|---|---|---|
| Wikidata P625 (CC0) whose references trace to a permitted source | Acceptable | `PERMITTED` |
| Wikidata P625 (CC0) with no reference, or whose references show an import from Wikipedia or another origin that cannot be traced further, and with no sign of a prohibited origin | Acceptable for the prototype only, with the limitation recorded | `UNTRACEABLE` (the honest label is kept) |
| Wikidata P625 whose references show an import from OpenStreetMap | **Not used** without a separate explicit licensing-policy approval (DEVELOPMENT_PLAN Q-22) | `PENDING`, with "awaiting Q-22" in `limitations_notes` |
| Wikidata P625 whose references show a known prohibited or unacceptable origin — including Google Maps and ISRO Bhuvan | **Never used** | `NOT_PERMITTED` |
| Curator's own field GPS reading | Acceptable; optional and not required (field workstream suspended) | `PERMITTED` |
| Official dataset whose licence permits reuse | Acceptable | `PERMITTED` |
| Coordinates shown on an official web page with no reuse licence (for example Kerala Tourism) | Not used without permission | — |
| OpenStreetMap | Comparison only (Section 5.6) | — |
| Google Maps or any Google product | Never (Section 6.1) | — |

**Recording a Wikidata coordinate.** The `coordinates` evidence-log row records:

- the item's QID and the item URL in `source_url`, for example `https://www.wikidata.org/wiki/Q…`;
- the value in `recorded_value`;
- the access date in `accessed_on`;
- in `underlying_references`, the P625 statement's references as shown on the item page (for example "imported from English Wikipedia"), or `none` when there is no reference;
- `provenance_status`;
- the remaining fields of Section 5.8.1;
- in `limitations_notes`, the provenance limitation in plain words, for example "Underlying source of the coordinate untraced; used under the prototype policy (Section 5.8)".

**How far to trace.** Read the statement's references on the item page and record what they show. No further tracing is required: no institutional enquiries and no tracing of the original survey. If the references show a prohibited origin, stop: the value is not used.

**What may not be claimed.**

- Write `licence_or_usage_basis` as facts, for example "Wikidata, CC0; underlying source untraced".
- Never write that a value is "licence-cleared", "legally permitted" or "verified".
- Having a coordinate is not verification. An `UNTRACEABLE` value has not been independently verified, and no record or text may imply that it has.
- This is the owner's risk decision for a prototype, not a legal opinion.

**Import rule for prototype records.**

- The coordinate's `provenance_status` must be `PERMITTED`, or `UNTRACEABLE` under the second row of the table above.
- `PENDING` and `NOT_PERMITTED` coordinates are never imported.

---

## 6. Sources and licensing

### 6.1 Google Maps (DEVELOPMENT_PLAN Q-19)

- Do not consult Google Maps or Google Maps Platform at any point while curating, including for a quick look, visual comparison, or confirming a value found elsewhere.
- No Google Maps content of any kind — coordinates, place details, opening hours, fees, descriptions, photographs, ratings, reviews, Street View imagery or business listings — enters any record.
- No Google link in any field. The importer rejects Google hosts in `source_url` and `image_source_url` and a `source_name` naming Google; it does **not** check `website_url` or `notes`, so the curator must.
- No value is accepted, rejected or adjusted by reference to Google Maps.

### 6.2 Copyright

Facts may be taken from a source with attribution in the evidence log. Text and images may not. Do not copy descriptions or images from Kerala Tourism or any other source without permission, and do not paraphrase closely.

### 6.3 Preferred sources

| Value | Prefer |
|---|---|
| Identity, district | Kerala Tourism, District Tourism Promotion Council, managing body |
| Opening hours, fees | Publicly available official information: the managing body's official page or notice, or another official body's public page (Kerala Tourism, a District Tourism Promotion Council, ASI, the Kerala Forest Department). Operator confirmation is not required (Section 6.5). |
| Protected monuments | Archaeological Survey of India, State Department of Archaeology |
| Forests, wildlife, waterfalls in forest areas | Kerala Forest Department |
| Coordinates | Production-quality standard: field GPS reading, a permitted official dataset, or a traced Wikidata statement (Section 5.5). Prototype policy: also an untraced Wikidata statement on the conditions of Section 5.8.2. |

### 6.4 What to record for every source

In the evidence log: source organisation, statement author, page or document title, URL, source type, access date (`accessed_on`), licensing or usage basis, and limitations (for example "page undated", "notice from 2019", "fee table lists adults only").

Source types are listed in Section 15.1. Keep the distinction clear:

- **Official** and **operator** evidence can verify a value.
- **Secondary** sources (news reports, guidebooks, travel sites, encyclopaedias, blogs) can be leads or cross-checks. They never verify hours or fees on their own.

### 6.5 Operator confirmation (not required)

**Operator confirmation is not required for any record.** No email, call, field visit or institutional approval is needed to curate or import a destination (owner decision, 2026-12-05).

- Publicly available official information is enough to document hours and fees (Sections 7.1, 8.1).
- The operator-verification and field-verification workstream is suspended. Its files are kept unchanged as historical records:
  - `data/curation/operator_verification_plan.md`;
  - `data/curation/field_verification_protocol.md`;
  - the operator contact research and the correspondence drafts, which are maintained separately as local records and intentionally excluded from the public repository.
- Do not send the drafted correspondence. Do not resume contact research.

If an operator confirmation is nonetheless received, it counts as operator evidence. Record:

- the organisation and the office or role that answered (for example "ticket office");
- the channel (`PHONE` or `EMAIL`);
- the date;
- the field confirmed;
- the outcome.

Do not record staff names, personal phone numbers or personal email addresses. Do not store the text of private correspondence in the repository; summarise the outcome.

---

## 7. Opening hours

### 7.1 Status

| `opening_hours_status` | Use when | Rows in `destination_opening_hours.csv` |
|---|---|---|
| `VERIFIED` | The whole record is verified and `last_verified_on` is set (a database rule) | Yes. A weekday with no rows **is closed**. |
| `UNVERIFIED` | A source gives hours, but the record is not fully verified | Yes. A weekday with no rows is **unknown**, not closed, unless it is a known weekly closure (Section 7.3). |
| `UNKNOWN` | No acceptable source states the hours | None |
| `ALWAYS_OPEN` | A source explicitly states unrestricted access with no opening hours | None |

Never infer `ALWAYS_OPEN` (for example, a beach is not "always open" unless a source says access is unrestricted).

**Sources for hours.**

- Publicly available official information (Section 6.3) is sufficient to record hours as `UNVERIFIED`. Operator confirmation is not required.
- A source, however official, does not make hours `VERIFIED`. That still needs a whole-record review with `last_verified_on` (Section 13.1), and no record relying on the prototype policy can have one.
- Where official information is insufficient, use `UNKNOWN`. Where it conflicts, follow Section 7.4.

### 7.2 Recording periods

- Times are `HH:MM`, 24-hour, Indian Standard Time; days are 1–7 with Monday = 1.
- Split hours (for example a midday break) are separate rows for the same day; at most 4 per day; periods may not overlap or touch, and none may cross midnight.
- Use the published opening and closing times. **`close_time` is always the published closing time.** A last-entry time is recorded only in `notes` (for example "Last entry 16:30 (source, retrieved YYYY-MM-DD)"); never shorten `close_time` to the last-entry time.

### 7.3 Closures

- **Weekly closing day — known weekly closure (Planner 1.2).** When an acceptable external source states that the destination closes on the same weekday every week, record one row per closed weekday in `data/destination_known_closures.csv` (`destination_slug,day_of_week,evidence_ids`; Monday = 1), citing the evidence rows (Section 7.3.1). This applies to every hours status except `ALWAYS_OPEN`, including `UNVERIFIED` and `UNKNOWN`. The planner (`regret2-lns-1.2`) never schedules the destination on that weekday, and the app shows the closure as its own line, for example "Closed on Mondays (published by source)".
- **A known closure is not a verified schedule.** It never changes `opening_hours_status` or `last_verified_on`, and it says nothing about the other weekdays. Do not add opening-hours rows for a closed weekday; the importer rejects the overlap (`KNOWN_CLOSURE_HOURS_CONFLICT`). Without a closures row, a weekday without hours rows under `UNVERIFIED`, and every weekday under `UNKNOWN`, stays unknown, not closed. State the closure in `notes` as well, with its source.
- **Changing or removing closures.** Rows for a destination replace its stored set of closures; a destination with no rows keeps its stored closures; a single `__CLEAR__` row in `day_of_week` (with empty `evidence_ids`) removes them all. A status change to `ALWAYS_OPEN` requires clearing the closures first.
- **Seasonal, festival, public-holiday, weather, occasional and temporary closures** are not modelled, even when a known weekly closure is recorded; this includes the national holidays that some sources list beside the weekly closing day. Record them only in `notes`, with their source; the planner cannot avoid them (ITINERARY_ENGINE L-04).

#### 7.3.1 Evidence for a known closure

Each closures row cites 1–10 evidence IDs from `data/curation/evidence_log.csv`, separated by `|` (for example `EV-0144|EV-0146`). The importer rejects the row unless every cited ID:

1. exists in the evidence log and is recorded there only once;
2. has the same `destination_slug` as the row;
3. has `field_name` `closures` or `opening_hours`;
4. is an external source: `evidence_role` `PRIMARY`, `CROSS_CHECK` or `CONFLICT`, and `source_type` not `CURATOR_ASSESSMENT`. Lead, comparison, derived and assessment rows do not qualify.

At least one cited ID must be `PRIMARY`. A `CONFLICT` row may be cited when its source disagrees on another detail, such as the times, but states the same closing day.

The importer checks only these columns. The curator must confirm that each cited source actually states the weekly closure on that weekday, and the owner approves new closures as part of the batch (Section 14).

*Current records (owner-approved 2026-12-23):* Hill Palace Museum, Monday (EV-0144, `PRIMARY`, Kerala State Archaeology Department; EV-0146, `CONFLICT`, Kerala Tourism), and Krishnapuram Palace Museum, Monday (EV-0156, `PRIMARY`, Kerala State Archaeology Department; EV-0158, `CONFLICT`, Kerala Tourism). Both cited `CONFLICT` sources are recorded as conflicts because their times differ from the managing body's; both state the Monday closure. Both destinations stay `UNVERIFIED`. Eravikulam National Park has no known closure and keeps its approved `HOURS_UNVERIFIED_NO_PERIODS` warning (RW-002).

### 7.4 Conflicting or outdated hours

Log each version in the evidence log with `verification_status = CONFLICTING` or `OUTDATED`. Never silently pick one.

| Situation | `opening_hours_status` | What to record |
|---|---|---|
| Credible sources conflict | `UNVERIFIED` | Rows for the version from the most recent official statement, the curator's choice and its reason in the evidence log, and the conflict explained in `notes`. Never `VERIFIED` while the conflict is unresolved. |
| A version is clearly superseded (for example an old page replaced by the managing body's current page) | Follow the current version | The old version logged as `OUTDATED`; no conflict note needed unless visitors could meet the old information. |
| No credible version exists | `UNKNOWN` | No rows; the sources found and why none is credible in the evidence log. |

---

## 8. Entry fees

### 8.1 Status

| `entry_fee_status` | Use when |
|---|---|
| `FREE` | A source **explicitly** states that entry is free. Absence of a fee on a page is not evidence. |
| `PAID` | A source confirms that an entry charge exists, including when the amount is unknown (amount columns empty). Amounts are optional. |
| `VARIES` | The adult admission amount itself legitimately changes according to a documented condition or fee schedule. See Section 8.1.1. |
| `UNKNOWN` | It is unknown whether a charge exists: no acceptable source makes a statement, or sources disagree on whether a charge exists (Section 8.4). |

**Decision table** (approved by the owner, 2026-12-05):

| Situation | `entry_fee_status` |
|---|---|
| Fixed charge, amount confirmed | `PAID` (amounts per Section 8.2) |
| Charge exists, amount unknown | `PAID`, amount columns empty |
| Adult admission amount changes under a documented condition or fee schedule | `VARIES` (both adult amount columns empty; variation explained in `notes`) |
| Explicitly free admission | `FREE` |
| Whether a charge exists is unknown | `UNKNOWN` |

**Sources for fees.**

- Publicly available official information (Section 6.3) is sufficient to set `entry_fee_status` and to record amounts and fee notes. Operator confirmation is not required.
- Where official information is insufficient or conflicting, follow this table and Section 8.4: `UNKNOWN`, or `PAID` with the amounts empty.

#### 8.1.1 `VARIES` (approved definition, 2026-12-05)

**`VARIES` means an admission charge applies, but its amount legitimately changes according to a documented condition or fee schedule.** The amount meant is the **adult admission amount itself** (established policy, 2026-12-05).

Examples:

- different published charges for weekdays and weekends;
- different published charges for seasonal periods;
- different published adult charges for documented ticket types or conditions.

`VARIES` **never** means:

- the fee amount is unknown (use `PAID` with the amounts empty);
- sources disagree about the amount (use `PAID` and describe the conflict, Section 8.4);
- a charge is suspected but not established (use `UNKNOWN`);
- admission is sometimes free and sometimes paid without a documented policy (use `UNKNOWN`, with the explanation in `notes`);
- fee differences that are not documented by the source (use `PAID` or `UNKNOWN` as the evidence supports);
- child versus adult pricing alone (use `PAID`; child rates go in `notes`, Section 8.3);
- domestic versus foreign pricing alone (use `PAID`, with the two amount columns per Section 8.2).

For every `VARIES` record:

1. Explain in `notes` what causes the variation, for example "Adult entry ₹X on weekdays, ₹Y on weekends and public holidays (source, retrieved YYYY-MM-DD)".
2. Record the supporting evidence in the evidence log (`field_name = entry_fee_status`), with the fee schedule or condition identified in `recorded_value` or `limitations_notes`.
3. Identify the applicable conditions or fee schedule from the source. Do not invent amounts or conditions, and do not reconstruct a schedule from scattered secondary figures.
4. Do not use `VARIES` merely because sources conflict.
5. Leave both adult amount columns empty. The importer rejects amounts with any status other than `PAID`, so the published amounts appear only in `notes`.

**Relationship to Sections 8.2 and 8.3 (established policy).** The existing documents model two kinds of difference without `VARIES` (TECHNICAL_DESIGN §B5):

- Indian and foreign adult charges are the two amount columns under `PAID`.
- Child, senior, student, camera and other charges go in `notes` under `PAID`.

So a fixed adult charge with a different child or foreign rate stays `PAID`. `VARIES` is only for cases where the adult admission amount itself changes with a documented condition, such as the day, the season or the ticket type.

**Consistency with the implementation** (inspected 2026-12-05). The definition needs no software change:

- **Database and models:** `EntryFeeStatus.VARIES` is defined in `backend/app/db/models/enums.py` and in the database enum check (initial-schema and catalogue migrations). The model's check constraint allows amounts only with `PAID`.
- **Importer:** accepts `VARIES`. An amount with any status other than `PAID` is an error (`FEE_AMOUNT_NOT_ALLOWED` / `FEE_AMOUNTS_REQUIRE_CLEAR`). This matches rule 5.
- **API:** the API schema allows `VARIES` (`backend/app/schemas/catalogue.py`). The API returns `{"status": "VARIES", "domestic_adult_inr": null, "foreign_adult_inr": null}`.
- **Android:** shows "Entry fee varies" with no amounts, and the record's `notes` (which carry the schedule) below it.
- **Tests:** the Android mapping and the displayed text are tested. No backend test uses `VARIES`.

One consequence: a `VARIES` record shows no amount in the fee line itself. Visitors see the amounts only in "Notes", so the notes must state the schedule clearly.

### 8.2 Amounts

- `entry_fee_domestic_adult_inr` and `entry_fee_foreign_adult_inr` are whole rupees, allowed only with `PAID`.
- Fill a column only when the source labels the amount for that visitor class (Indian/domestic or foreign).
- **Adult fee without a nationality distinction:** status `PAID`, **both** amount columns empty, and the published fee in `notes`, for example: "Published adult entry fee: ₹50; nationality-specific applicability not stated (source, retrieved YYYY-MM-DD)." Do not split, copy or infer separate rates. The app then shows "Entry fee charged. Amounts by visitor type not confirmed." with the notes below it.
- **Never enter `0` for an unknown amount.** `0` means the source states a charge of zero for that class.

### 8.3 Other charges

Child, senior, student, camera, video, parking and activity charges have no columns. Record them in `notes` with their source when evidenced.

### 8.4 Conflicts

Log every version in the evidence log.

| Situation | `entry_fee_status` | Amount columns | `notes` |
|---|---|---|---|
| Sources agree a charge exists but disagree on amounts | `PAID` | Empty for any visitor class whose amount cannot be established; filled only where the sources agree on a labelled amount | Describe the conflict |
| Sources disagree on whether a charge exists | `UNKNOWN` | Empty | Describe the conflict |

---

## 9. Descriptions

- `short_description` (required, ≤ 300 characters) and `description` (optional, ≤ 5,000 characters) are **original, neutral and factual**.
- No copied or closely paraphrased source text, no promotional language or superlatives ("must-see", "most beautiful"), no unsupported claims.
- Drafting aids, including AI tools, may be used. The curator checks every factual claim against a permitted source recorded in the evidence log (`field_name = description_claim`, one row per claim) and approves the final text; the curator is accountable for it. Under the prototype policy one `description_claim` row may cover all claims of a short description, listing the supporting sources in `limitations_notes`. Every claim is still checked; keep prototype descriptions short and factual so that this stays easy.
- Descriptions are never generated automatically, either by the importer or by the application.
- Do not mention drafting tools in the description.

---

## 10. Images

- **No images in the initial pilot.** Leave all five image columns (`image_ref`, `image_attribution`, `image_licence`, `image_alt_text`, `image_source_url`) empty; the app shows a category placeholder.
- A future image needs documented provenance and licensing permission, owner approval (DEVELOPMENT_PLAN Q-04), and one of the allowed licences: `CC0`, `PUBLIC_DOMAIN`, `CC-BY-4.0`, `CC-BY-SA-4.0`, `OWN` (TECHNICAL_DESIGN §B8.2). All five columns are then filled together. Never use an image from Google or from a page whose licence is not stated.

---

## 11. Visit durations

### 11.1 Category defaults (DEVELOPMENT_PLAN A-07)

Approved 2026-12-04. These are **provisional planning assumptions for an ordinary visit, not measured or verified visit times**. They live only in `data/categories.csv`.

| Order | Code | Name | Default visit (min) |
|---:|---|---|---:|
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

Changing a default is a data change to `categories.csv` and **requires explicit owner approval**, recorded before the change is made. A curator may propose a change but never makes one on their own judgement.

### 11.2 `typical_visit_minutes`

- Fill it **only** with a duration stated by an official or operator source for that attraction (10–600 minutes), for example a guided tour of fixed length.
- Never enter an estimate, a copied category default, or a figure from a secondary source.
- When it is empty, the app shows the category default as "typical for category" and the planner flags `VISIT_DURATION_DEFAULTED`.
- A curator's own estimate may be recorded in the evidence log as `field_name = curator_visit_estimate` with `evidence_role = LEAD`. It is never stored in a destination file.

---

## 12. Proximity and duplicate warnings

### 12.1 What the importer reports

The importer warns, and never merges or suppresses:

| Code | Trigger |
|---|---|
| `DUPLICATE_NAME` | Same folded name in the same district |
| `SIMILAR_NAME` | Name similarity ≥ 0.85 in the same district |
| `NEARBY_DESTINATIONS` | Two destinations less than 200 m apart, in any district |
| `MISSING_FROM_CSV` | A destination in the database is absent from `destinations.csv` |

These warnings are prompts for review. They are never removed, filtered or hidden in code or data (TECHNICAL_DESIGN §B8.5).

### 12.2 Duplicate or distinct?

- **A duplicate** (same attraction, renamed slug, sub-feature recorded twice): correct the data.
- **Two distinct attractions:** both may be kept only with an **owner-approved entry** in `data/curation/reviewed_warnings.csv`. Approve an entry only when the evidence shows:
  1. distinct identities;
  2. different visitor experiences;
  3. independent value as a visit;
  4. separate entrances, tickets or opening hours, where applicable.

The entry records the warning code, both slugs, the reported distance, the reasons, the supporting evidence (evidence-log IDs), outstanding uncertainties and the owner's approval. **It does not resolve or suppress the warning**, which keeps appearing in every report while both records exist. It records that the owner reviewed and accepted it.

### 12.3 Reviewed pilot pair: Mattancherry Palace and Paradesi Synagogue

The project documents record this pair (TECHNICAL_DESIGN §B8.5):

- They are about 117 m apart in Kochi, so the importer will report `NEARBY_DESTINATIONS` for them.
- They are distinct attractions: separate identities; a palace museum and an active synagogue; different opening regimes. Separate entrances are **not yet confirmed**.
- Paradesi Synagogue has been imported (2026-12-13); Mattancherry Palace has not been imported and is not ready for import.

Two different approvals apply to a nearby pair, and they must not be confused:

| Approval | Meaning | Status for this pair |
|---|---|---|
| **1. Retain as separate candidates** | Both places may be researched and curated as two destinations rather than merged as a duplicate. | **Approved** by the owner. |
| **2. Proximity-warning exception for import** | An approved `reviewed_warnings.csv` entry, so that their `NEARBY_DESTINATIONS` warning is an accepted warning in a dry run (Section 12.4). | **Not approved.** |

Consequences:

- Approval 1 does not imply approval 2. Until approval 2 is recorded, any dry run containing both records has an unapproved warning and the batch cannot be accepted.
- **No register row exists, and none may be fabricated or pre-filled as approved.** A row may be added with `owner_approval_status = PENDING` only once the supporting evidence exists. `APPROVED` is entered only after the owner has actually approved it, with the owner's reference and date. No approval may be entered on the owner's behalf.
- The warning stays visible in every report, before and after approval.
- Before approval 2 is requested, the curator investigates and records each attraction's public entrance or access point, and whether entrances, tickets and hours are separate (Section 12.2, item 4).

**Update (owner decisions, 2026-12-05).**

- Mattancherry Palace is on Hold and deferred from the prototype catalogue (Section 4.1). This pair is therefore not expected in the first import.
- If Mattancherry returns, everything above applies unchanged.
- The proposal to replace register entries with a one-line note in the import review log (REC-07) was **rejected**. The register and Sections 12.2–12.4 stay in force for every nearby pair.

### 12.4 Dry runs, `--strict` and acceptance

- A normal dry run **succeeds with warnings** (exit code `0`).
- `--strict` **rejects any warning** (exit code `1`). Because a reviewed pair's warning recurs on every run, `--strict` can never pass once such a pair exists. Do not use `--strict` to try to make warnings go away, and do not combine it with `--deactivate-missing` (TECHNICAL_DESIGN §B8.4).
- An import is **accepted** only on a non-strict dry run where:
  1. there are **zero errors**;
  2. every pair warning matches an **approved** register entry with the same warning code and the same slug pair, and a reported distance within 25 m of the register's distance;
  3. every other warning is corrected or individually approved by the owner;
  4. the review, file checksums and owner approval are recorded in `data/curation/import_review_log.csv`;
  5. the import that follows uses **byte-identical** files.

---

## 13. Verification date and import readiness

### 13.1 `last_verified_on`

- It applies to the **whole record**, not to individual fields (DEVELOPMENT_PLAN A-11).
- Set it only when a whole-record review has verified every essential field: identity, district and categories, the access coordinate and its provenance, opening hours and fee status. It is the date that review was completed.
- Record that review in the evidence log as `field_name = record_review`.
- Dates for individual fields belong in the evidence log (`accessed_on` and `recorded_at`), not in the destination files.
- A record whose fields are only partly confirmed keeps `last_verified_on` empty, so its hours stay `UNVERIFIED` (only a verified record may have `VERIFIED` hours).
- A record using a building-point fallback is never given `last_verified_on`.
- A record relying on the prototype policy — a representative point that is not a confirmed entrance, or an `UNTRACEABLE` coordinate (Section 5.8) — is never given `last_verified_on`. The meaning of `last_verified_on` is unchanged (DEVELOPMENT_PLAN A-11).

### 13.2 Verified records

A Verified record is imported after a reviewed dry run (Section 14).

### 13.3 Conditionally acceptable records

A Conditionally acceptable record may be imported only when **all** of these are met:

1. identity is established (Section 3);
2. the coordinate is defensible:
   - under the production-quality standard: provenance `PERMITTED`, offset within the bands of Section 5.2, and any required explanation and owner acceptance recorded;
   - or, for a prototype record, under Section 5.8: an acceptable source and provenance status, plausibility recorded, and any approximation stated in `notes`;
3. every unknown value is explicit (`UNKNOWN` statuses, empty amounts, no guessed durations);
4. limitations are documented in the evidence log and, where visitors need them, in `notes`;
5. relevant exceptions are owner-approved: reviewed warnings (Section 12) for every record; and, under the production-quality standard, building-point fallbacks and offsets over 100 m;
6. a reviewed non-strict dry run has **zero errors**;
7. every warning is corrected or owner-approved (Section 12.4).

### 13.4 Hold records

**Never imported.** Keep a Hold candidate's research in the evidence log only; it has no row in any importer input file.

### 13.5 What the importer checks and what it cannot

| The importer enforces (errors) | The curator and owner must check |
|---|---|
| File format, required columns, types and lengths | That the place is a real, distinct, publicly accessible attraction |
| District and category codes; primary category listed | That district and categories are supported by evidence |
| Kerala sanity box and 6-decimal limit for coordinates | That the point and its provenance meet Section 5 (production-quality standard) or Section 5.8 (prototype policy), and that an approximate point is stated as approximate in `notes` |
| `source_name` present; `source_retrieved_on` on new records | That the sources are permitted and support the values |
| Google hosts in `source_url` and `image_source_url`; Google in `source_name` | No Google content or links in `notes`, `website_url` or any other field; Google Maps never consulted |
| `https://` URLs | That `website_url` is the official site |
| Amounts only with `PAID`; amounts ≥ 0 | That `FREE` is explicitly evidenced and no `0` stands for an unknown amount |
| `VERIFIED` hours need `last_verified_on`; hours structure | That the hours and `last_verified_on` reflect a real whole-record review |
| Known closures: known slug, weekday 1–7, one row per weekday; cited evidence IDs exist and meet the destination, field, role and external-source rules, with at least one `PRIMARY`; no overlap with hours rows; not `ALWAYS_OPEN` | That each cited source really states the weekly closure for that weekday; that holiday and occasional closures stay in `notes` |
| Image group complete and licence on the allow-list | That no image is included in the pilot |
| Duplicate and proximity **warnings** | Whether each warning is a duplicate or an approved exception; register matching |
| — | Readiness status; Hold records excluded; owner approvals recorded |
| — | Descriptions original, neutral and claim-checked |
| — | That the imported files are byte-identical to the reviewed ones (compare the printed SHA-256 checksums) |

---

## 14. Import workflow

All commands run in a terminal whose **working directory is `backend/`**, with the project's virtual environment. The data directory is the repository-root `data/`, passed as `--data-dir ..\data` (resolved against `backend/`):

```
.venv\Scripts\python -m app.cli.import_catalogue --data-dir ..\data --dry-run --report <path outside data\>
.venv\Scripts\python -m app.cli.import_catalogue --data-dir ..\data
```

Exit codes: `0` success (warnings allowed), `1` validation failure (errors, or any warning with `--strict`), `2` database failure, `3` usage error. A dry run validates, applies the change plan inside a transaction and rolls it back, so nothing is written. The import is a patch: an empty optional cell keeps the stored value, and removal needs `__CLEAR__`, `is_active = false` or `--deactivate-missing` (TECHNICAL_DESIGN §B8.3, §B8.4).

The first import must include `data/categories.csv` with the 13 approved categories.

**Migration first (Planner 1.2).** The importer reads and writes the known-closures table on every run, so the database must be at migration `b3e9f2a71c58` or later before any import with the Planner 1.2 code (TECHNICAL_DESIGN §B11). Migrations are applied only with the owner's approval.

### Steps

1. **Prepare destination records.** Add or update rows in `data/destinations.csv` and `data/destination_opening_hours.csv`, and for known weekly closures in `data/destination_known_closures.csv`, for records that are Verified or Conditionally acceptable. Never add a Hold record.
2. **Complete evidence logging.** Every value in those rows is supported by the evidence log. For the production-quality standard, every coordinate has the full provenance of Section 5.5. For prototype records, at least the minimum evidence set of Section 15.4 is recorded.
3. **Review identity and coordinates.** Check Section 3. For the production-quality standard, check the access point, offset band, provenance status, fallback rules and owner acceptances of Section 5. For prototype records, check the representative-point and source rules of Section 5.8.
4. **Review fees, hours, descriptions and licensing.** Check Sections 6–10: no Google content or links, no copied text, no images, unknowns explicit, `FREE` evidenced, no `0` for unknown amounts, closures in `notes`, and every known weekly closure backed by qualifying evidence (Section 7.3.1).
5. **Review proximity and duplicate warnings expected for this batch.** Correct duplicates; for distinct nearby attractions, prepare the register entry and obtain the owner's approval (Section 12).
6. **Run a normal dry run** (without `--strict`), writing the JSON report outside `data\`. Note the SHA-256 checksums it prints: three, or four when `destination_known_closures.csv` is present. The evidence log's checksum is not printed; when closures are part of the batch, record it separately.
7. **Resolve errors and document approved warnings.** Fix every error and re-run until there are zero errors. Match every remaining warning to an approved register entry or obtain the owner's individual approval. Each data change means a new dry run and new checksums.
8. **Review the final batch.** Record the batch in `data/curation/import_review_log.csv`: file names, checksums, dry-run outcome, error and warning counts, register entries relied on, individually approved warnings and the owner's approval of the import.
9. **Import only the exact files that passed review.** Run the import without `--dry-run` and confirm that the checksums it prints match the reviewed ones. If anything differs, stop: do not import, and start again from step 6.
10. **Record the outcome** in the same import-review-log row: import exit code, outcome, date and time, and whether the checksums matched.

---

## 15. Record templates (column reference)

All three files are UTF-8, comma-separated, with one header row. Dates are ISO 8601 `YYYY-MM-DD`; timestamps are ISO 8601 with offset, for example `2026-12-05T14:30:00+05:30`. Lists inside a cell are separated by `|`. Quote a cell that contains a comma, quote or line break (RFC 4180). Append new rows; correct a mistake with a new row that references the old one rather than deleting history.

**Time zones (2026-12-09).**

- `recorded_at` is the actual time the row is written, taken from the system clock (never a typed constant), as an ISO 8601 timestamp with an explicit UTC offset. Evidence-log rows use `+05:30`. Historical values keep the offset they were written with; never convert or rewrite them silently.
- `accessed_on` is a date only: the calendar date of access in the curator's configured local timezone, which is the operating-system timezone of the curation machine (at present W. Europe Standard Time, UTC+01:00, or UTC+02:00 in summer).
- Apply both rules to every future row. Existing `accessed_on` values are not changed.
- Because the two fields use different timezone contexts, their calendar dates can differ (for example a row written at `2026-12-10T01:05:59+05:30` for a source consulted on local date `2026-12-09`). That difference alone is not an error.

### 15.1 `data/curation/evidence_log.csv`

One row per piece of evidence for one field of one destination. A destination has many rows; one field may have several (primary source, cross-check, conflicting source).

For prototype curation, only the columns marked as mandatory in Section 15.4 must be filled; the others are optional and may be left empty. The template itself is unchanged.

| Column | Content |
|---|---|
| `evidence_id` | Unique, never reused, for example `EV-0001` |
| `destination_slug` | The destination's slug (or intended slug for a candidate) |
| `field_name` | A `destinations.csv` column name, or one of: `identity`, `coordinates`, `opening_hours`, `closures`, `fee_other`, `curator_visit_estimate`, `description_claim`, `record_status`, `record_review`, `import_coordinates` (derived import coordinate, Section 5.7.1) |
| `recorded_value` | The value as recorded, or a concise reference to it (coordinates as `latitude,longitude`) |
| `evidence_role` | `PRIMARY`, `CROSS_CHECK`, `COMPARISON`, `LEAD`, `CONFLICT`, `ASSESSMENT` (curator assessment rows only), `DERIVED` (`import_coordinates` rows only, Section 5.7.1) |
| `source_type` | `OFFICIAL`, `OPERATOR_CONFIRMATION`, `FIELD_OBSERVATION`, `OPEN_DATASET`, `SECONDARY`, `COMPARISON_ONLY` (OpenStreetMap), `CURATOR_ASSESSMENT` (`record_status`, `record_review` and `import_coordinates` rows, owner screening decisions, and `recorded_at` corrections including clarifications of them; not external evidence, Section 4; a screening decision is not a readiness status, which only a `record_status` row records) |
| `evidence_channel` | `WEBSITE`, `DOCUMENT`, `NOTICE`, `PHONE`, `EMAIL`, `FIELD_VISIT`, `DATASET` |
| `source_organisation` | Organisation that published or confirmed the information |
| `statement_by` | Who made the statement (organisation, office or role; never a personal name of staff) |
| `source_title` | Page, document or dataset title |
| `source_url` | `https://` URL, if any; never a Google URL |
| `accessed_on` | Date the source was consulted or the confirmation received |
| `licence_or_usage_basis` | For example "facts only, text not copied", "CC0", "own field reading", "ODbL, comparison only" |
| `underlying_source` | The original source behind a republished value (coordinates especially) |
| `underlying_references` | For Wikidata, the P625 statement's references; otherwise the citation chain |
| `provenance_status` | Coordinates: `PERMITTED`, `UNTRACEABLE`, `NOT_PERMITTED`, `PENDING` |
| `coordinate_precision` | Coordinates: decimal places and implied resolution |
| `source_reliability` | `HIGH`, `MEDIUM`, `LOW` |
| `access_confidence` | Coordinates: `ACCESS_POINT_CONFIRMED`, `ACCESS_POINT_PROBABLE`, `ON_ATTRACTION_FALLBACK`, `FEATURE_ONLY`, `UNKNOWN` |
| `offset_to_access_point_m` | Coordinates: offset in metres, if measured |
| `confidence_band` | Coordinates: `A`, `B`, `C`, or `HOLD` (Section 5.2) |
| `cross_check_reference` | Independent cross-check, for example an evidence ID or `OSM way 123456789, 42 m` |
| `verification_status` | `CONFIRMED`, `PROVISIONAL`, `CONFLICTING`, `OUTDATED`, `UNTRACEABLE`, `REJECTED` |
| `owner_acceptance_ref` | Reference and date of an owner acceptance (offset over 100 m, building fallback), if needed |
| `limitations_notes` | Limitations, conflicts, explanations, operator-confirmation outcome |
| `curator_ref` | Curator reference (role or agreed initials) |
| `recorded_at` | Timestamp the row was written |

### 15.2 `data/curation/reviewed_warnings.csv`

One row per owner-reviewed importer warning.

| Column | Content |
|---|---|
| `register_id` | Unique, never reused, for example `RW-001` |
| `warning_code` | Exact importer code, for example `NEARBY_DESTINATIONS` |
| `warning_message` | The warning text as printed by the importer |
| `warning_category` | `PROXIMITY`, `DUPLICATE_NAME`, `SIMILAR_NAME`, `MISSING_FROM_CSV`, `OTHER` |
| `destination_slugs` | All slugs the warning names, `\|`-separated |
| `pair_slug_a`, `pair_slug_b` | For pair warnings, the two slugs in alphabetical order; empty otherwise |
| `reported_distance_m` | Distance printed by the importer, for proximity warnings |
| `distance_tolerance_m` | Matching tolerance; 25 under the current rule |
| `review_rationale` | Why the warning is accepted (distinct identities, different experiences, independent visit value, separate entrances/tickets/hours) |
| `supporting_evidence_ids` | Evidence-log IDs, `\|`-separated |
| `outstanding_uncertainties` | What is still unconfirmed |
| `owner_approval_status` | `PENDING`, `APPROVED`, `REJECTED`, `WITHDRAWN` |
| `owner_approval_ref` | Reference to the owner's approval |
| `owner_approved_on` | Approval date |
| `review_status` | `OPEN`, `ACTIVE`, `SUPERSEDED`, `CLOSED` |
| `reviewed_by` | Curator reference |
| `reviewed_on` | Review date |
| `notes` | Anything else |

### 15.3 `data/curation/import_review_log.csv`

One row per reviewed batch: the final dry run and the import that follows it.

| Column | Content |
|---|---|
| `batch_id` | Unique, for example `IMP-2026-001` |
| `reviewed_at` | Timestamp of the review |
| `reviewer_ref` | Curator reference |
| `data_dir` | `..\data` (relative to `backend/`) |
| `categories_file`, `destinations_file`, `hours_file` | The three input file names |
| `categories_sha256`, `destinations_sha256`, `hours_sha256` | Checksums printed by the reviewed dry run |
| `dry_run_command` | Exact command used |
| `dry_run_exit_code` | `0`, `1`, `2` or `3` |
| `dry_run_outcome` | `PASSED`, `PASSED_WITH_WARNINGS`, `FAILED` |
| `error_count`, `warning_count` | Counts from the dry run |
| `dry_run_report_path` | Where the JSON report was written |
| `reviewed_warning_ids` | Register IDs relied on, `\|`-separated |
| `individually_approved_warnings` | Other warnings approved by the owner, with references |
| `owner_approval_ref` | Owner's approval of this import |
| `import_command` | Exact command used |
| `import_exit_code` | `0`, `1`, `2` or `3` |
| `import_outcome` | `IMPORTED`, `REJECTED`, `FAILED`, `NOT_RUN` |
| `import_at` | Timestamp of the import |
| `import_checksums_match` | `true` if the import printed the reviewed checksums, otherwise `false` |
| `notes` | Anything else |

### 15.4 Minimum evidence for prototype curation

The lightweight evidence set was approved by the owner on 2026-12-05 (REC-05). The templates and their columns are unchanged; this section only says what must be filled.

**Mandatory rows per destination.** About five evidence rows plus the curator's status row:

| `field_name` | Covers |
|---|---|
| `identity` | Name, district and categories, with the official source and an independent identifier (for example the Wikidata QID) |
| `coordinates` | The stored coordinate and its source (Section 5.8) |
| `opening_hours` | The hours and status, or why they are `UNKNOWN` |
| `entry_fee_status` | The fee status, and any amounts or fee notes |
| `description_claim` | The sources supporting the description's claims (Section 9) |
| `record_status` | The curator's readiness assessment (Section 4) |

Add further rows when the evidence needs them:

- a conflicting or outdated source (Section 1, principle 8; Sections 7.4 and 8.4);
- a `typical_visit_minutes` value (Section 11.2);
- closures stated in `notes`.

**Mandatory columns.**

| Rows | Mandatory columns |
|---|---|
| Every evidence row | `evidence_id`, `destination_slug`, `field_name`, `recorded_value`, `source_type`, `source_organisation`, `source_url` (when the source has one), `accessed_on`, `licence_or_usage_basis`, `limitations_notes` |
| `coordinates` rows, in addition | `underlying_references` (or `none`), `provenance_status`, `access_confidence`, `cross_check_reference` |
| `record_status` and `record_review` rows | As Section 4: `source_type = CURATOR_ASSESSMENT`, `evidence_role = ASSESSMENT`, `source_url` empty, and the evidence IDs relied on in `limitations_notes` |

All other columns are optional.

**Not required for prototype curation:**

- one row per individual field;
- tracing a coordinate beyond the references shown on its Wikidata item;
- field-by-field institutional provenance research;
- operator confirmation;
- field GPS readings.

The unchanged rules still apply:

- no fabricated values;
- no search snippets as evidence;
- no Google content;
- conflicts are recorded, not hidden.
