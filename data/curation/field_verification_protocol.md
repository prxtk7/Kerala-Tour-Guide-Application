# Kochi Pilot — Field Verification Protocol

| Item | Value |
|---|---|
| Purpose | A repeatable procedure for establishing visitor-access coordinates in the field |
| Candidates | Mattancherry Palace, Paradesi Synagogue, Hill Palace Museum, Cherai Beach |
| Prepared | 2026-12-05 |
| Policy | `data/CURATION_GUIDE.md` §5 (Coordinates), §6.1 (No Google Maps), §13 (Verification) |
| Background evidence | `data/curation/kochi_pilot_evidence_review.md` |
| Status | **Protocol only.** No field visit has been scheduled or carried out. No coordinate has been collected. |

Candidate statuses are unchanged:

| Candidate | Status |
|---|---|
| Mattancherry Palace | Conditionally acceptable |
| Paradesi Synagogue | Conditionally acceptable |
| Hill Palace Museum | Conditionally acceptable |
| Cherai Beach | Hold |

The Mattancherry–Paradesi proximity-warning exception remains unapproved.

---

## 1. Purpose and limits

Field GPS collection is meant to establish four things:

1. **The actual public visitor access point:** where visitors really enter.
2. **The identity of the entrance being measured:** which gate or door it is, and evidence that it serves visitors.
3. **A defensible coordinate source:** the curator's own reading, which the guide accepts as a permitted origin (§5.5) once it has been reviewed.
4. **The measurement's accuracy and limitations,** recorded honestly.

A GPS reading does **not** verify opening hours, fees, destination identity, district, categories or any other factual field.

- Posted notices seen during a visit (hours or fee boards) can be recorded as separate evidence (`source_type = FIELD_OBSERVATION`, `evidence_channel = NOTICE`). They are assessed on their own merits under guide §7 and §8, not by virtue of the GPS reading.
- Answers from ticket-office staff are operator confirmations, recorded under `data/curation/operator_verification_plan.md` §6.

**Precision is not validity.** A reading can be numerically precise and still be at the wrong gate. A reading at the right gate can have only modest accuracy. The two are assessed separately (Section 6).

---

## 2. Equipment and source restrictions

- **Equipment:** a phone or handheld GNSS receiver able to show latitude and longitude in decimal degrees and its estimated horizontal accuracy in metres.
- **No Google Maps (guide §6.1):**
  - Do not read, capture or confirm coordinates in Google Maps or any Google Maps-based app.
  - Do not use a Google basemap to judge where the entrance is.
  - Use an app that shows the device's own GNSS position and accuracy. Record the app and version.
- **Device settings:** enable the device's high-accuracy location mode and disable battery-saver location limits, if available. Record the settings used.
- **OpenStreetMap:** an offline OSM-based map may be used to navigate and to find the leads listed in Section 3. Never copy an OSM coordinate into a record (guide §5.6).
- **What the accuracy figure means:** the displayed accuracy is the device's own estimate, not a guarantee. For example, Android documents its figure as a radius at 68% confidence. A phone reading is **not survey-grade**; typical phone accuracy in open sky is several metres, and it is worse near tall walls, under trees or in narrow lanes. Record what the device shows. Do not claim better.

---

## 3. Candidate-specific field targets

The OSM leads below are listed by object ID from the evidence review. They help find the place; they are **not** coordinates to record.

### 3.1 Mattancherry Palace

- **Target:** the actual public visitor entrance in use, and the ticket counter.
- **Leads:** two OSM "Elephant Gate" entrance nodes, 671528117 (about 58 m from the Wikidata point) and 671528112 (about 151 m). They may be the same gate mapped twice, or two gates.
- **Distinguish** the visitor entrance from other gates, service entrances, temple entrances and exits. Record each gate seen, with a short description.
- **Record the point only after confirming its visitor function,** through at least one of:
  - a ticket counter at or just inside the entrance;
  - official signage;
  - visitors being admitted there;
  - a ticket-office answer.
- **Extra observation:** note whether the entrance is separate from the Paradesi Synagogue entrance. Record the walking route and approximate walking distance between the two entrances. This is evidence for a future warning-exception request, not an approval.

### 3.2 Paradesi Synagogue

- **Target:** the public visitor entrance or the ticket-counter access point.
- **Leads:** OSM node 6778954644 ("Synagogue Ticket", about 26 m from the Wikidata point) and the pedestrian way 25978884 ("Synagogue Lane").
- **Distinguish** the visitor entrance from neighbouring buildings, shops and other doors on the lane.
- If the ticket counter and the entrance door are at different places, record both. Treat as the access point the place where visitors begin the visit (usually the ticket counter), and explain the choice.

### 3.3 Hill Palace Museum

- **Target:** the compound's public visitor gate, plus the ticket counter if it is elsewhere.
- **Do not substitute** a building centroid, the palace building, OSM entrance node 13759126793 (probably a building door) or any internal museum building. The building-point fallback is not allowed for this large compound (guide §5.3).
- **Leads for approach only:** parking way 1503412068; the "Hill Palace" bus stops; the "Hill Palace Junction" node. No compound gate is mapped.
- If there are several public gates, record each and identify the main one visitors use (by signage, the ticket counter, or a ticket-office answer).
- If no defensible gate point can be established, record that. Under the guide the candidate would then move to **Hold**; that is the owner's and curator's review decision, not a field decision.

### 3.4 Cherai Beach

- **Target:** a specific, publicly accessible visitor entrance or access point, for example a public road end, an official parking-area entrance or a walkway start.
- **A coordinate on the beach itself is not automatically an adequate access point.**
- **Leads:** parking ways 1273006118 and 1273006116; attraction node 11821528333; the "Cherai Beach Road" ways and relation 19220467.
- **Survey and record several public access points.** For each, record public status, signage, parking, facilities and any restrictions. Then propose one as the main access, with a written rationale.
- The proposed main access point **remains subject to owner review**. Cherai stays **Hold** until the owner accepts a defensible access point and the rest of the guide is met.

---

## 4. Measurement procedure

Follow these steps at each access point.

1. **Check access and safety.** Confirm that the location is publicly accessible and safe to approach (Section 7). If it is not, stop, and record why.
2. **Identify the entrance.** Physically identify the entrance and establish its visitor function (Section 3). Write a short description: its name, the street or lane, signage, and where the ticket counter is.
3. **Position.** Stand at the actual visitor-access point: the public side of the gate or doorway, or the ticket counter where the visit begins, without obstructing anyone. If you cannot stand there, stand as close as is safe and permitted. Record the estimated distance and direction to the true access point.
4. **Record the source.** Note the device, the app and version, the location settings and the collection method (for example "phone GNSS, high-accuracy mode, three readings").
5. **Stabilise.** Keep the device still in open view of the sky as far as possible. Wait until the displayed accuracy stops improving (typically 30–60 seconds or more), then record.
6. **Record the accuracy.** Write down the displayed horizontal accuracy and its units with each reading.
7. **Take several readings.** Where practical, take at least three readings. Between readings, step away a few metres and return, or wait a minute, so the readings are not simply repeats of one fix.
8. **Record date and time.** Note the date and local time for each reading, with the timezone (IST, UTC+05:30).
9. **Check consistency.** Note the largest distance between any two readings. If it exceeds the largest displayed accuracy, mark the set as **inconsistent**, note likely causes (walls, trees, a narrow lane), and repeat later if possible.
10. **Photographs.** Take photographs of the entrance or access signage only where photography is permitted (Section 7). Give each photograph a reference ID. These photographs are curation evidence only: they never enter the catalogue (guide §10), and they are stored in an owner-approved location outside the repository.
11. **Restrictions and uncertainty.** Record any access restrictions, closures seen, ambiguities about which entrance serves visitors, and anything that limits confidence.
12. **No adjustment.** Never alter, nudge, average towards or selectively choose readings to match Wikidata, OpenStreetMap, an earlier report or any other source. Record readings exactly as displayed, with at most 6 decimal places (guide §5.7). Do not add digits to suggest more precision.

### 4.1 Choosing the final reading

- If the readings are consistent, select either:
  - the reading with the best (smallest) displayed accuracy; or
  - the component-wise median of the readings.

  State which method was used. Use the same method throughout a visit.
- If the readings are inconsistent, do not select a final reading on site. Record all of them and flag the set for review or a repeat visit.
- Write the selection rationale in the field record.

---

## 5. Field evidence record

Complete one record per access point measured. This structure is for the curator's **field sheets only**: it is not a database table and not a column set for the existing CSV templates, and **no field or column is added to either**. The reviewed result is later summarised into `evidence_log.csv` rows using its existing columns (Section 6.3).

| Item | Content |
|---|---|
| Destination candidate | Name and provisional slug (operator plan §1.1) |
| Access-point description | Which entrance or gate; street or lane; signage; ticket-counter position; how its visitor function was established |
| Readings | For each: latitude, longitude (decimal degrees, WGS 84 as shown by the device), displayed horizontal accuracy (m), local time |
| Device or GPS source | Device, app and version, location settings |
| Collection method | Stabilisation time, number of readings, movement between readings, standing position relative to the access point |
| Consistency | Largest distance between readings; consistent or inconsistent |
| Final selected reading | Latitude, longitude; selection method and rationale (Section 4.1) |
| Offset from true access point | 0 if taken at the access point; otherwise the estimated distance and direction, and why |
| Collection date and time | Date; local time range; timezone (IST, UTC+05:30) |
| Collector reference | Curator reference (role or agreed initials; no personal details) |
| Photograph references | IDs of permitted photographs, if any; storage location reference |
| Public-access confirmation | How public access was confirmed (signage, open gate, visitors entering, ticket office) and any limits on it (hours, closures seen) |
| Nearby mapped features compared | OSM object type and ID with the measured distance only (for example `OSM node 671528117, 6 m`), and the Wikidata point's distance |
| Limitations and uncertainty | Obstructions, ambiguity about the entrance, inconsistent readings, anything not completed |
| Completion status | `COMPLETED`, `PARTIAL` or `NOT_COMPLETED`, with the reason |

---

## 6. Coordinate acceptance review

A field reading is **not** automatic approval. A curator reviews it against guide §5, and owner acceptance is recorded where the guide requires it.

### 6.1 Distance bands

The offset is the distance between the coordinate to be stored and the best-evidenced visitor-access point (guide §5.2).

- When the reading was taken at the access point and is stored as is, the offset is the recorded standing offset (normally 0), and the device accuracy is noted separately.
- When another candidate coordinate is under consideration (for example a Wikidata point), its offset is measured to the field reading.

| Band | Offset | Requirement |
|---|---|---|
| A | Up to 25 m | Normal evidence. |
| B | Over 25 m to 100 m | Written explanation. |
| C | Over 100 m to 250 m | Written explanation **and** explicit owner acceptance. Expected primarily for large compounds; for other attractions, a particularly strong justification is needed. |
| — | Over 250 m | **Hold.** |

The bands are review triggers. **Meeting a band does not establish that a coordinate is valid**, and never makes a record Verified by itself.

### 6.2 Separate assessments

Each of these is assessed and recorded on its own. One does not imply another.

| Assessment | Question | Recorded in |
|---|---|---|
| Coordinate precision | What resolution and displayed accuracy does the reading have? | `coordinate_precision` (for example "6 dp; displayed accuracy 5 m") |
| Source reliability | Was the method followed? Were the readings consistent and the conditions reasonable? | `source_reliability` (`HIGH`, `MEDIUM`, `LOW`) with the reason |
| Visitor-access confidence | Was the visitor function of this entrance confirmed? | `access_confidence`: `ACCESS_POINT_CONFIRMED` only when the visitor function was established on site; otherwise `ACCESS_POINT_PROBABLE` or `UNKNOWN` |
| Correct public entrance | Is this the main public entrance (not a service gate, exit or internal building)? Does it agree with any operator answer? | `limitations_notes`, `cross_check_reference` |
| Defensibility of method and evidence | Is the field record complete, unadjusted and reproducible? | `limitations_notes`, `verification_status` |

A reading may be accurate but fail the entrance assessment (wrong gate). Or it may be at the right gate but have only modest accuracy. Only when all five assessments are satisfactory, and owner acceptance is recorded where needed, does the coordinate's provenance become `PERMITTED` (own field reading).

### 6.3 Evidence-log entry (later step)

The reviewed result becomes one `field_name = coordinates` row, plus any notice rows:

- `source_type = FIELD_OBSERVATION`
- `evidence_channel = FIELD_VISIT`
- `licence_or_usage_basis = own field reading`
- the selected value in `recorded_value`
- the assessments above in their columns
- OSM and Wikidata comparisons in `cross_check_reference` (IDs and distances only)

No row is written by this protocol.

---

## 7. Safety and practical limitations

- Do not enter restricted, staff-only or closed areas. Stay in places open to the public during public hours.
- Do not trespass, climb, or interfere with operations, queues, worship or traffic. Comply with staff and security instructions.
- Respect photography restrictions. The synagogue and the museums may restrict photography; ask if unsure, and do not photograph where it is not permitted.
- Do not photograph people or private areas unnecessarily. Frame photographs on the entrance or signage; avoid identifiable faces where possible.
- Respect places of worship: observe dress, footwear and conduct rules, and do not measure inside a place of worship.
- Do not collect coordinates from unsafe or inaccessible positions: road carriageways, sea-facing edges, the surf zone, rooftops, or areas affected by weather or tides. At Cherai, take readings at landward public access points, not in the water or on unstable ground.
- Record when field verification cannot be completed, and why (closed, restricted, unsafe, entrance ambiguous, readings inconsistent). An incomplete visit is a valid outcome; never fill the gap with an estimate.
