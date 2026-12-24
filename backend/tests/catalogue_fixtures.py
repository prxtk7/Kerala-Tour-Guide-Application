"""Synthetic catalogue CSV fixtures (never real destination data; DEVELOPMENT_PLAN Q-19)."""

import csv
from pathlib import Path
from typing import Any

from app.services.catalogue_csv import CATEGORY_COLUMNS, DESTINATION_COLUMNS, HOURS_COLUMNS

CATEGORIES: list[dict[str, Any]] = [
    {"code": "BEACH", "name": "Beach", "default_visit_minutes": 120, "display_order": 1},
    {"code": "HERITAGE", "name": "Heritage", "default_visit_minutes": 90, "display_order": 2},
    {"code": "MUSEUM", "name": "Museum", "default_visit_minutes": 60, "display_order": 3},
    {"code": "WILDLIFE", "name": "Wildlife & Nature", "default_visit_minutes": 240, "display_order": 4},
    {"code": "ADVENTURE", "name": "Adventure", "default_visit_minutes": 180, "display_order": 13},
]


def destination(slug: str = "synthetic-alpha", **overrides: Any) -> dict[str, Any]:
    """A complete, valid synthetic row; every column present."""
    row: dict[str, Any] = {column: "" for column in DESTINATION_COLUMNS}
    row.update(
        {
            "slug": slug,
            "name": f"Synthetic {slug.removeprefix('synthetic-').title()}",
            "district": "ERNAKULAM",
            "category_codes": "HERITAGE",
            "latitude": "10.000000",
            "longitude": "76.000000",
            "short_description": "Synthetic test record.",
            "opening_hours_status": "UNKNOWN",
            "entry_fee_status": "UNKNOWN",
            "source_name": "Synthetic test source",
            "source_retrieved_on": "2026-10-01",
        }
    )
    row.update(overrides)
    return row


def hours(slug: str, day: int, open_time: str, close_time: str) -> dict[str, Any]:
    return {"destination_slug": slug, "day_of_week": day, "open_time": open_time, "close_time": close_time}


def write_csv(path: Path, columns: tuple[str, ...], rows: list[dict[str, Any]]) -> None:
    with path.open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(columns), lineterminator="\n")
        writer.writeheader()
        for row in rows:
            writer.writerow(row)


def write_catalogue(
    data_dir: Path,
    destinations: list[dict[str, Any]],
    opening_hours: list[dict[str, Any]] | None = None,
    categories: list[dict[str, Any]] | None = None,
) -> Path:
    data_dir.mkdir(parents=True, exist_ok=True)
    write_csv(data_dir / "categories.csv", CATEGORY_COLUMNS, categories or CATEGORIES)
    write_csv(data_dir / "destinations.csv", DESTINATION_COLUMNS, destinations)
    write_csv(data_dir / "destination_opening_hours.csv", HOURS_COLUMNS, opening_hours or [])
    return data_dir


# Planner 1.2: known weekly closures and the curation evidence log they cite.
KNOWN_CLOSURES_COLUMNS = ("destination_slug", "day_of_week", "evidence_ids")
EVIDENCE_LOG_COLUMNS = (
    "evidence_id",
    "destination_slug",
    "field_name",
    "evidence_role",
    "source_type",
    "source_title",
)


def closure(slug: str, day: object, evidence_ids: str) -> dict[str, Any]:
    return {"destination_slug": slug, "day_of_week": day, "evidence_ids": evidence_ids}


def evidence(
    evidence_id: str,
    slug: str,
    field_name: str = "closures",
    role: str = "PRIMARY",
    source_type: str = "OFFICIAL",
) -> dict[str, Any]:
    return {
        "evidence_id": evidence_id,
        "destination_slug": slug,
        "field_name": field_name,
        "evidence_role": role,
        "source_type": source_type,
        "source_title": "Synthetic evidence row",
    }


def write_known_closures(
    data_dir: Path,
    closures: list[dict[str, Any]],
    evidence_rows: list[dict[str, Any]] | None = None,
) -> None:
    """Write the optional closures file and, when given, a synthetic evidence log."""
    write_csv(data_dir / "destination_known_closures.csv", KNOWN_CLOSURES_COLUMNS, closures)
    if evidence_rows is not None:
        (data_dir / "curation").mkdir(parents=True, exist_ok=True)
        write_csv(data_dir / "curation" / "evidence_log.csv", EVIDENCE_LOG_COLUMNS, evidence_rows)
