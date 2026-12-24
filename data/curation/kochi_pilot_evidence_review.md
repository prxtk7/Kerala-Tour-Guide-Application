# Kochi Pilot — Evidence Review (first pass)

| Item | Value |
|---|---|
| Candidates | Mattancherry Palace, Paradesi Synagogue, Hill Palace Museum, Cherai Beach |
| Research dates | 2026-12-04 to 2026-12-05 (all sources accessed 2026-12-05 unless stated) |
| Policy applied | `data/CURATION_GUIDE.md` (revised 2026-12-05) |
| Nature | Investigative record. **Not** an approval, not an evidence-log entry and not an import record. No destination record has been created. The three CSV templates in `data/curation/` are untouched. |

---

## 1. Executive summary

- **No candidate is import-ready, and none can be Verified.** No candidate has a coordinate with `PERMITTED` provenance, and no candidate's visitor-access point is confirmed.
- **Statuses are unchanged:** Mattancherry Palace, Paradesi Synagogue and Hill Palace Museum stay **Conditionally acceptable**; Cherai Beach stays **Hold**. Hill Palace is at risk of moving to Hold if no defensible compound gate can be established.
- **Coordinates:**
  - **Mattancherry Palace:** the Wikidata coordinate traces to the ISRO/NRSC Bhuvan geoportal, whose terms forbid redistribution of coordinates without written permission, so it is `NOT_PERMITTED`.
  - **Paradesi Synagogue** and **Cherai Beach:** the Wikidata coordinates were imported from English Wikipedia, so they are not approved (Q-22).
  - **Hill Palace Museum:** the Wikidata coordinate has no reference (`UNTRACEABLE`).
  - **Recommendation:** field GPS readings at the access point for all four.
- **Hours:**
  - **Paradesi Synagogue:** the operator's own site and Kerala Tourism agree on current hours. The older hours used in the earlier research are outdated.
  - **Mattancherry Palace** and **Hill Palace Museum:** hours are published by Kerala Tourism (the state tourism department), not by the managing bodies. They need operator confirmation.
  - **Cherai Beach:** no hours source.
- **Fees:**
  - **Hill Palace Museum:** Kerala Tourism publishes an adult fee of ₹50 and a child fee of ₹10, with no nationality distinction. Secondary sources conflict.
  - **The other three:** no official source states whether a charge exists.
- **Mattancherry and Paradesi pair:**
  - Keeping both as separate candidates is approved.
  - The proximity-warning exception for import is **not** approved.
  - Separate entrances are still unconfirmed: the leads found are about 58 m (palace) and 26 m (synagogue) from the current Wikidata points.
- **Earlier research:** the earlier Kochi verification report (scratchpad, 2026-12-04) is no longer available in this session. Its findings were not reused as evidence. Every claim below was rechecked against sources that could be accessed, or is marked unresolved.

---

## 2. Methodology and source restrictions

### 2.1 Method

1. **Wikidata:** read each item's P625 (coordinate location) statement and its references through the Wikidata API (`https://www.wikidata.org/w/api.php?action=wbgetentities&ids=<Q>`). The underlying source was traced where a reference exists.
2. **Underlying sources:** the terms of the underlying coordinate source were read where one was referenced (Bhuvan).
3. **OpenStreetMap comparison:**
   - Nearby objects were queried through the Overpass API (`https://overpass-api.de/api/interpreter`; OSM data as of 2026-12-04T23:55Z).
   - Only object type, ID and distance from the candidate point are recorded here. Distances are great-circle distances computed locally.
   - **No OSM coordinate is reproduced in this report or proposed for any record.**
4. **Official pages:** hours, fees, the responsible authority and site extent were read on official pages: Kerala Tourism, the Archaeological Survey of India (ASI) and the operator site.
5. **Secondary material** (blogs, travel sites, social-media posts) was used only as a lead or to flag conflicts.
6. **Recording:** every claim is labelled with one of the evidence classes in Section 2.3.

### 2.2 Restrictions observed

- **No Google Maps in any form.** The Paradesi Synagogue official site embeds a Google Maps widget (map, rating, plus code, coordinates). That widget content was **disregarded** and is not recorded anywhere.
- **No copied text or photographs.** Facts only are recorded. No descriptions were drafted.
- **Search-result excerpts are not evidence.** Where only an excerpt was seen, this is stated and the claim is treated as unresolved.
- **OSM is comparison and field-lead only** (Q-22).
- **No data written:** nothing was written to the evidence log, the warnings register, the import log or any importer input file.

### 2.3 Evidence classes used

| Label | Meaning |
|---|---|
| **VERIFIED-SOURCE** | Read directly on an official or operator page; the fact is stated there. This does not make the destination field "verified" in the Section 13 sense. |
| **SECONDARY** | Read on a non-official page, or seen only as a search excerpt. A lead or a conflict flag only. |
| **COMPARISON** | OpenStreetMap object and distance. |
| **INFERENCE** | Curator reasoning from the evidence; not a source statement. |
| **UNRESOLVED** | Needs operator confirmation or field verification. |

### 2.4 Sources that could not be accessed

| Source | Result |
|---|---|
| Kerala Tourism Cherai Beach page `https://www.keralatourism.org/destination/cherai-beach-kochi/179` | Timed out (2026-12-04), then a proxy tunnel error (`ERR_TUNNEL_CONNECTION_FAILED`, 2026-12-05). **Not read.** |
| Kerala State Department of Archaeology sites (`keralaarchaeology.org`, `archaeology.kerala.gov.in`) | No connection from the research environment. **Not read.** |
| ASI Thrissur Circle site (`asithrissurcircle.gov.in`) | No connection. **Not read.** |
| ASI e-ticket portal `https://asi.paygov.org.in/asi-webapp/#/ticketbooking` | JavaScript application; content not readable. **Not read.** |
| ASI ticketed-monuments list, pages 2–12 (`https://asi.nic.in/pages/m_category/isTicketed/monument/HQ`) | Only page 1 was read. Mattancherry does not appear on page 1, and **the other pages were not checked**. |
| Bhuvan ASI monuments layer itself | Only the archived application page (Wayback, 2018-07-24) was read; the coordinate value is not visible in it. |
| Earlier Kochi report (scratchpad) | Deleted before this session; not used. |

---

## 3. Evidence tables per candidate

### 3.1 Mattancherry Palace (starting status: Conditionally acceptable)

| Field | Finding | Class | Source (accessed 2026-12-05) |
|---|---|---|---|
| Identity | Wikidata Q1267941, "Mattancherry Palace". | VERIFIED-SOURCE | `https://www.wikidata.org/wiki/Q1267941` |
| Identity / authority | Listed as "Archaeological Museum, Mattancherry Palce, Kochi" (sic) among ASI site museums. | VERIFIED-SOURCE | ASI, "Museums", `https://asi.nic.in/pages/Museums` |
| Candidate coordinate | 9.958269857, 76.259359 (Wikidata P625; precision 1e-8, which is far finer than any real accuracy). | VERIFIED-SOURCE (value only) | Wikidata API |
| Coordinate reference | P854 `http://bhuvan.nrsc.gov.in/governance/culture_monuments` ("ISRO's Geoportal"), retrieved 2018-09-05. The archived application states "version 1.0 data" and an NRSC/ISRO disclaimer. | VERIFIED-SOURCE | Wikidata; `https://web.archive.org/web/20180724060436/http://bhuvan.nrsc.gov.in/governance/culture_monuments` |
| Coordinate licence | Bhuvan terms: without prior written authorisation, users may not copy or make derivative works of the content, redistribute or publish it, or mass-download content including "numerical latitude or longitude coordinates"; content is "for viewing purposes only". | VERIFIED-SOURCE | NRSC, "Terms", `https://bhuvan.nrsc.gov.in/terms.php` |
| Provenance decision | `NOT_PERMITTED` without written NRSC/ISRO authorisation. Wikidata's CC0 does not override the underlying terms. | INFERENCE | — |
| OSM comparison | way 53018554 "Dutch Palace" (tourism=museum): 9 m. way 722671018 "Mattancherry Dutch Palace Complex": 45 m. node 671528117 "Elephant Gate" (barrier=entrance): 58 m. node 671528112 "Elephant Gate": 151 m. | COMPARISON | `https://www.openstreetmap.org/way/53018554`, `/way/722671018`, `/node/671528117`, `/node/671528112` |
| Access point | Unconfirmed. The Wikidata point sits about 9 m from the museum building, so it is a feature point, not an entrance. OSM gives two "Elephant Gate" nodes 58 m and 151 m away: either a duplicate or two gates. Which is the public visitor entrance is unknown. | INFERENCE / UNRESOLVED | — |
| Opening hours | "10:00 A.M. - 05:00 P.M. on all days except Fridays." | VERIFIED-SOURCE (state tourism department, not the managing body) | Kerala Tourism, `https://www.keralatourism.org/destination/mattancherry-palace-kochi/178/` |
| Hours, older source | Legacy Kerala Tourism GIS page: 10:00–17:00, closed Fridays. Agrees. | VERIFIED-SOURCE (old) | `http://www.keralatourism.org/map/giskerala/info/Mattancherry%20Palace.htm` |
| Hours, comparison | OSM way 53018554 `opening_hours` "09:00-17:00; Fr off": the opening time differs. | COMPARISON | OSM |
| Fee | No official source read states whether a charge exists. OSM has `fee=yes` (comparison only). Secondary travel sites give ₹2–₹20 for Indian visitors, and one site notes that published figures differ widely. | UNRESOLVED / SECONDARY | `https://irisholidays.com/kochi/mattancherry-palace`, `https://www.explorebees.com/Kochi/attraction/Mattancherry-Palace/pl90066` (search excerpts only) |
| Responsible authority | ASI. Tender references name a sub-circle office at Mattancherry Palace under the ASI Thrissur Circle (search excerpt only). | VERIFIED-SOURCE (ASI site museum listing) / SECONDARY (circle) | `https://asi.nic.in/pages/Museums` |
| Confirmation route | ASI Thrissur Circle, or the site museum's ticket office, for hours, the fee table, the visitor entrance and the Friday closure. | INFERENCE | — |

### 3.2 Paradesi Synagogue (starting status: Conditionally acceptable)

| Field | Finding | Class | Source (accessed 2026-12-05) |
|---|---|---|---|
| Identity | Wikidata Q3495970. | VERIFIED-SOURCE | `https://www.wikidata.org/wiki/Q3495970` |
| Identity | Kerala Tourism destination page "Synagogue, Mattancherry". | VERIFIED-SOURCE | `https://www.keralatourism.org/destination/synagogue-mattancherry/163` |
| Operator site | `https://paradesisynagogue.com/` presents itself as the synagogue's official site. The site does not name the managing body on its homepage. | VERIFIED-SOURCE | Operator site |
| Candidate coordinate | 9.95722222, 76.25944444 (Wikidata P625; whole arc-seconds, about 30 m resolution). | VERIFIED-SOURCE (value only) | Wikidata API |
| Coordinate reference | P143 "imported from Wikimedia project: English Wikipedia". | VERIFIED-SOURCE | Wikidata |
| Provenance decision | Not approved: a Wikipedia import with no traceable origin, so it falls under Q-22 and is `UNTRACEABLE`. | INFERENCE | — |
| OSM comparison | way 589578696 "Mattancherry Paradesi Synagogue" (Q3495970): 33 m. node 6778954644 "Synagogue Ticket" (shop=ticket): 26 m. way 25978884 "Synagogue Lane" (pedestrian): 44 m. | COMPARISON | `https://www.openstreetmap.org/way/589578696`, `/node/6778954644`, `/way/25978884` |
| Access point | Unconfirmed. The ticket-counter object is a field lead, 26 m from the Wikidata point; Band B if it is confirmed as the access point. Access is by a pedestrian lane. | COMPARISON / UNRESOLVED | — |
| Distance to Mattancherry Palace | 117 m between the two Wikidata points. | INFERENCE (computed) | — |
| Opening hours | Synagogue and museum: Sunday–Thursday 10am–6pm, Friday 10am–2pm, closed Saturday. Visitors go barefoot in the inner hall. | VERIFIED-SOURCE (operator) | `https://paradesisynagogue.com/` |
| Hours, cross-check | Kerala Tourism: "Sunday to Thursday: 10:00 A.M. to 06:00 P.M.; Friday: 10:00 A.M. to 02:00 P.M.; Saturday Holiday." Agrees. | VERIFIED-SOURCE | `https://www.keralatourism.org/destination/synagogue-mattancherry/163` |
| Hours, outdated | Legacy Kerala Tourism GIS page: 10:00–12:00 and 15:00–17:00, closed Friday and Saturday. OSM way 589578696 has the same older regime. Both are superseded by the operator's current page. | VERIFIED-SOURCE (old) / COMPARISON | `http://www.keralatourism.org/map/giskerala/info/Synagogue.htm` |
| Hours, comparison | OSM node 6778954644 "Su-Th 10:00-18:00; Fr 10:00-14:00". Agrees with the current hours. | COMPARISON | OSM |
| Closures | The operator site lists 2026 Jewish-holiday closures: Passover 2–3 and 8–9 April; 22 May; 23 July; 12–13 September; 20–21 September; 27 September; 3–4 October. Chanukah 4–12 December is listed without closure dates. | VERIFIED-SOURCE (operator) | `https://paradesisynagogue.com/` |
| Closures, unverified | Social-media posts report a closure on 6–8 December 2026 and an annual maintenance closure from 27 July to 5 August. Not confirmed on the operator site. | SECONDARY / UNRESOLVED | Facebook and Instagram posts (not read in full) |
| Fee | Neither the operator site nor Kerala Tourism states a fee. OSM has a ticket-counter object (comparison only). | UNRESOLVED | — |
| Responsible organisation | Not named on any official page read. | UNRESOLVED | — |
| Confirmation route | The organisational contact address published on the operator site: ask for the fee, the managing body's name, the visitor entrance, and any annual maintenance closure. | INFERENCE | `https://paradesisynagogue.com/` |

### 3.3 Hill Palace Museum (starting status: Conditionally acceptable)

| Field | Finding | Class | Source (accessed 2026-12-05) |
|---|---|---|---|
| Identity | Wikidata Q5762228 "Hill Palace". | VERIFIED-SOURCE | `https://www.wikidata.org/wiki/Q5762228` |
| Identity / extent | Kerala Tourism describes a 52-acre palace complex with 49 buildings, which confirms a **large compound**. | VERIFIED-SOURCE | `https://www.keralatourism.org/destination/hill-palace-museum/182` |
| Candidate coordinate | 9.9528, 76.3639 (Wikidata P625; 4 dp, about 11 m resolution). The earlier-recorded point 9.952806, 76.363889 is 1.4 m from it. | VERIFIED-SOURCE (value only) | Wikidata API |
| Coordinate reference | None. | VERIFIED-SOURCE | Wikidata |
| Provenance decision | `UNTRACEABLE`. | INFERENCE | — |
| Point acceptance | This is a point on the palace building. **Not accepted** as the access point: large compounds may not use a building fallback (guide §5.3). | Policy | `data/CURATION_GUIDE.md` §5.3 |
| OSM comparison | way 232010668 "Thrippunithura Hill Palace" (building): 30 m. node 13759126793 (entrance=main): 28 m, probably a building door, not the compound gate. way 216651733 "Hill Palace Complex" (tourism=museum, Q5762228): 71 m to its centre. Parking way 1503412068: 231 m. Bus stops "Hill Palace" (nodes 5377832022, 9362413285, 9388068946): 273–298 m. node 649118870 "Hill Palace Junction": 287 m. **No compound gate or barrier is mapped.** | COMPARISON | `https://www.openstreetmap.org/way/216651733` and the IDs listed |
| Access point | Unknown. The compound's public visitor gate and ticket counter have not been located in any source. | UNRESOLVED | — |
| Opening hours | "09:00 A.M. to 12:30 P.M. & 02:00 P.M. to 04:30 P.M. on all days except Mondays." The children's park is open till 18:00. | VERIFIED-SOURCE (state tourism department, not the managing body) | `https://www.keralatourism.org/destination/hill-palace-museum/182` |
| Hours, older source | Legacy Kerala Tourism GIS page: 09:00–12:30 and 14:00–16:30, closed Mondays. Agrees. | VERIFIED-SOURCE (old) | `http://www.keralatourism.org/map/giskerala/info/Hill%20Palace%20Museum.htm` |
| Hours, comparison | OSM way 216651733 "Tu-Su 09:00-12:30, 14:00-16:30". Agrees. | COMPARISON | OSM |
| Hours, conflict | A secondary blog attributes 09:00–13:00 and 14:00–17:00 to the Kerala Archaeology Department. | SECONDARY | Blog, not an official source |
| Fee | "Entrance Fee: Adult - Rs. 50/- Children (5-12) - Rs. 10/-". No nationality distinction; no foreign-visitor or camera fee stated. | VERIFIED-SOURCE (state tourism department) | `https://www.keralatourism.org/destination/hill-palace-museum/182` |
| Fee, conflict | Secondary sources give adult fees of ₹20, ₹30 or ₹50. | SECONDARY | Travel sites and blogs |
| Responsible authority | Kerala State Department of Archaeology, according to secondary sources only (social-media posts, blogs). The department's own sites were unreachable. | SECONDARY / UNRESOLVED | Search excerpts |
| Confirmation route | Kerala State Department of Archaeology or the museum ticket office: hours, fees by visitor class, camera fee, and the visitor gate. | INFERENCE | — |

### 3.4 Cherai Beach (starting status: Hold)

| Field | Finding | Class | Source (accessed 2026-12-05) |
|---|---|---|---|
| Identity | Wikidata Q10957902. | VERIFIED-SOURCE | `https://www.wikidata.org/wiki/Q10957902` |
| Identity, official | The Kerala Tourism page exists in the site's URL structure but **could not be read** (Section 2.4). | UNRESOLVED | `https://www.keralatourism.org/destination/cherai-beach-kochi/179` |
| Candidate coordinate | 10.142269444, 76.178255556 (Wikidata P625; whole arc-seconds, about 30 m). | VERIFIED-SOURCE (value only) | Wikidata API |
| Coordinate reference | P143 imported from English Wikipedia. | VERIFIED-SOURCE | Wikidata |
| Provenance decision | Not approved (Q-22, `UNTRACEABLE`). | INFERENCE | — |
| Existing discrepancy | Earlier research described the point as "on the sand". On recheck it lies about **6 m outside** (landward of) the OSM beach polygon way 25977369. That polygon is about 2,037 m long north–south, so the point is neither on the mapped beach nor at an identified access. | COMPARISON / INFERENCE | `https://www.openstreetmap.org/way/25977369` |
| Extent | A Kerala Tourism newsletter excerpt calls it a "10.5-kilometre long beach". This was seen as a search excerpt only, and the page was not read. Either way, the place is extended. | SECONDARY / UNRESOLVED | `https://www.keralatourism.org/newsletter/news/2003/ernakulam-dtpc-plans-it-big-for-cherai-beach-in-next-phase/615` (excerpt only) |
| OSM comparison | node 11821528333 "Cherrai Beach" (tourism=attraction): 221 m. Parking way 1273006118: 188 m. Parking way 1273006116: 270 m. "Cherai Beach Road" ways 902938725 (423 m), 902938726 (531 m) and 289361336 (996 m); relation 19220467. | COMPARISON | OSM IDs listed |
| Access point | No defensible public access point is established. The nearest mapped parking area (188 m) and the attraction node (221 m) are leads only. Which access should represent "Cherai Beach" is undecided. | UNRESOLVED | — |
| Opening hours | No source found. | UNRESOLVED (`UNKNOWN`) | — |
| Fee | No source found. | UNRESOLVED (`UNKNOWN`) | — |
| Responsible authority | Unestablished. The 2003 newsletter title names Ernakulam DTPC plans for the beach (excerpt only); the current manager of the access is unknown. | SECONDARY / UNRESOLVED | As above |
| Other | A Muziris Heritage page excerpt mentions a walkway and a children's park. Excerpt only; not read. | SECONDARY | `https://www.keralatourism.org/muziris/picture-gallery/cherai-beach-1/7` (excerpt only) |

---

## 4. Coordinate provenance and visitor-access assessment

| Candidate | Candidate point origin | Provenance status | Access confidence | Offset to best lead | Band (provisional) | Assessment |
|---|---|---|---|---|---|---|
| Mattancherry Palace | Wikidata, from Bhuvan (NRSC/ISRO) | `NOT_PERMITTED` | `FEATURE_ONLY` | 58 m to the OSM "Elephant Gate" node 671528117 (lead; second gate node at 151 m) | B, **if** that gate is confirmed as the visitor entrance | Point unusable as it stands. A field reading at the confirmed public entrance is needed, or written NRSC permission plus an entrance cross-check. |
| Paradesi Synagogue | Wikidata, from English Wikipedia | `UNTRACEABLE` | `FEATURE_ONLY` | 26 m to the OSM ticket-counter node 6778954644 (lead) | B, **if** the ticket counter is confirmed as the visitor access point | A field reading at the synagogue entrance or ticket counter on the lane is needed. |
| Hill Palace Museum | Wikidata, no reference | `UNTRACEABLE` | `FEATURE_ONLY` (building point, not accepted) | Unknown: no compound gate mapped or published | Undetermined | Large compound, so no building fallback. The visitor gate must be located in the field. If no defensible gate point is established, the policy requires **Hold**. |
| Cherai Beach | Wikidata, from English Wikipedia | `UNTRACEABLE` | `UNKNOWN` | 188 m to the nearest mapped parking area (lead) | Undetermined | Extended place with no defensible access point, so **Hold**. Choosing and recording a main public access in the field is a prerequisite. |

Alternative permitted sources investigated:

- **Bhuvan (NRSC/ISRO):** usable only with written authorisation. A request is possible but not made.
- **Kerala Tourism legacy GIS directory:** `http://www.keralatourism.org/map/giskerala/` contains shapefile archives (for example `TSpots1.zip`). The licence is unknown, so they were **not downloaded or used**. This is a possible official dataset if Kerala Tourism grants permission, but its age and point semantics are unknown.
- **OpenStreetMap:** not usable for coordinates (Q-22). It provides field leads only.
- **Conclusion:** field GPS is the only currently available permitted route for all four candidates.

---

## 5. Opening-hour and fee evidence

### 5.1 Opening hours (what the policy would allow today)

| Candidate | Best current version | Agreement | Status the evidence supports | Notes content needed |
|---|---|---|---|---|
| Mattancherry Palace | 10:00–17:00, closed Friday (Kerala Tourism) | Legacy Kerala Tourism agrees; OSM opens 09:00 | `UNVERIFIED` | Friday closure; source is the state tourism department, not ASI; ASI hours unconfirmed. |
| Paradesi Synagogue | Sunday–Thursday 10:00–18:00, Friday 10:00–14:00, Saturday closed (operator; Kerala Tourism agrees) | Older 10–12 and 15–17 regime superseded | `UNVERIFIED` (whole record not verified) | Saturday closure; Jewish-holiday closures per the operator's yearly list; barefoot in the inner hall. |
| Hill Palace Museum | 09:00–12:30 and 14:00–16:30, closed Monday (Kerala Tourism) | Legacy Kerala Tourism and OSM agree; one secondary source differs | `UNVERIFIED` | Monday closure; the secondary conflict noted; the managing body unconfirmed. |
| Cherai Beach | None | — | `UNKNOWN` (never `ALWAYS_OPEN` without a source) | — |

### 5.2 Entry fees

| Candidate | Evidence | Status the evidence supports | Amount columns | Notes content needed |
|---|---|---|---|---|
| Mattancherry Palace | No official statement read; secondary figures conflict | `UNKNOWN` | Empty | Fee unconfirmed; ASI to confirm. |
| Paradesi Synagogue | No official statement | `UNKNOWN` | Empty | — |
| Hill Palace Museum | Kerala Tourism: adult ₹50, children (5–12) ₹10; no nationality distinction | `PAID` | **Both empty** (guide §8.2) | "Published adult entry fee: ₹50; children (5–12) ₹10; nationality-specific applicability not stated; foreign-visitor and camera fees not stated (Kerala Tourism, retrieved 2026-12-05)." Secondary sources give ₹20 or ₹30, so operator confirmation is needed. |
| Cherai Beach | None | `UNKNOWN` | Empty | — |

`VARIES` is not used for any candidate (guide §8.1: meaning undefined, owner decision pending).

---

## 6. Unresolved uncertainties

1. **Mattancherry Palace:**
   - which gate is the public visitor entrance (two OSM "Elephant Gate" nodes, 58 m and 151 m away);
   - whether a charge exists and its amounts by visitor class;
   - whether the opening time is 09:00 or 10:00;
   - whether Mattancherry is on the ASI ticketed list (pages 2–12 not checked).
2. **Paradesi Synagogue:**
   - the public entrance and ticket counter;
   - whether a fee is charged;
   - the managing body's name;
   - the annual maintenance closure claimed on social media;
   - whether its entrance, ticketing and hours are fully separate from the palace (needed for the warning-exception request).
3. **Hill Palace Museum:**
   - the location of the compound's public gate and ticket counter;
   - which authority manages it (secondary sources only);
   - current fees by visitor class and the camera fee;
   - the secondary hours conflict.
4. **Cherai Beach:**
   - which public access should represent the destination;
   - whether any official page describes the access;
   - the managing authority;
   - hours and fees, if any;
   - the beach length (10.5 km in an unread excerpt versus about 2 km mapped in OSM).
5. **All four:**
   - no coordinate with permitted provenance;
   - Kerala Tourism's own terms of use were not reviewed (facts only are used and no text is copied).

---

## 7. Operator confirmation requirements

| Candidate | Contact | Confirm |
|---|---|---|
| Mattancherry Palace | ASI Thrissur Circle, or the Mattancherry Palace site-museum ticket office | Opening hours and weekly closure; fee table (Indian, foreign, child, camera); public visitor entrance; whether e-tickets apply |
| Paradesi Synagogue | The organisational contact published on `paradesisynagogue.com` | Fee (if any); managing body's name; visitor entrance; annual maintenance closure; whether the 2026 holiday list is complete |
| Hill Palace Museum | Kerala State Department of Archaeology, or the Hill Palace ticket office | Managing authority; hours; fees by visitor class and camera fee; the main visitor gate |
| Cherai Beach | DTPC Ernakulam or the local body responsible for the beach (to be identified) | Main public access point; any access restrictions, hours or charges |

Record outcomes as described in guide §6.5: organisation and role only, no personal names or personal contacts.

---

## 8. Recommended field-verification actions

1. **Mattancherry Palace:** GPS reading at the public visitor entrance actually in use and at the ticket counter. Note both "Elephant Gate" locations and which one visitors use. Photograph the posted hours and fee board for the curator's own reference only; no images enter the catalogue.
2. **Paradesi Synagogue:** GPS reading at the synagogue's public entrance or ticket counter on Synagogue Lane. Confirm the entrance is separate from the palace's, and record the walking distance between the two entrances.
3. **Hill Palace Museum:** GPS reading at the compound's main public gate and ticket counter. Record whether visitors enter from the parking area or the main road, and the posted hours and fees.
4. **Cherai Beach:** survey the principal public access points (road ends and parking areas). Record GPS readings and facilities, and propose one main access with a rationale for owner review.
5. For each reading: record the device, the date and the stated accuracy, and the evidence-log fields from guide §5.4–§5.5.

---

## 9. Updated candidate-status recommendations

| Candidate | Starting status | Recommended | Reason |
|---|---|---|---|
| Mattancherry Palace | Conditionally acceptable | **Conditionally acceptable** (no change) | Identity solid (ASI site museum, Wikidata, Kerala Tourism). Coordinate `NOT_PERMITTED` and entrance unknown, but both can be resolved in the field. |
| Paradesi Synagogue | Conditionally acceptable | **Conditionally acceptable** (no change) | Identity and current hours established from the operator. Coordinate `UNTRACEABLE`; fee unknown; entrance lead 26 m away. |
| Hill Palace Museum | Conditionally acceptable | **Conditionally acceptable** (no change), **flagged for owner attention** | Large compound; building point rejected; no gate evidence yet. If field work cannot establish a defensible gate, policy requires **Hold**. |
| Cherai Beach | Hold | **Hold** (no change) | Extended place, no defensible access point, untraceable coordinate, official page unread. |

No candidate is recommended for Verified.

---

## 10. Blockers preventing import

**General blockers (all four candidates):**

1. No coordinate with `PERMITTED` provenance; field GPS at the visitor access point is outstanding.
2. No visitor-access point confirmed, so no offset band can be assigned.
3. No evidence-log rows recorded. This review is not evidence-log content.
4. No original descriptions drafted or claim-checked.
5. The importer input files do not exist. Creating them is out of scope for this step.

**Candidate-specific blockers:**

6. **Mattancherry Palace and Paradesi Synagogue:** the proximity-warning exception for import is **not approved**, and no register entry exists. Entrance evidence is needed before approval can be requested.
7. **Mattancherry Palace:** the Bhuvan-derived coordinate cannot be used without written NRSC/ISRO authorisation.
8. **Hill Palace Museum:** the compound gate is unknown, and the building fallback is not available.
9. **Cherai Beach:** Hold. It cannot appear in any importer input file.
10. **Operator confirmations** in Section 7 are outstanding. They are not strictly required for a Conditionally acceptable import, but they are needed before any record can be Verified.
