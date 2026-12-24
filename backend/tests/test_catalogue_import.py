"""Catalogue CSV importer (TECHNICAL_DESIGN §B8): file format, per-cell validation, patch
semantics with ``__CLEAR__``, effective-record validation, opening hours, missing
destinations, duplicates, dry run, idempotence, rollback and the CLI.

All data is synthetic (DEVELOPMENT_PLAN Q-19).
"""

import json
import shutil
from datetime import date, time
from pathlib import Path
from typing import Any

import pytest
from sqlalchemy import Engine, func, select, text
from sqlalchemy.orm import Session

from app.cli import import_catalogue as cli
from app.core.text import fold
from app.db.models import Category, Destination, DestinationOpeningHours, destination_categories
from app.db.session import create_session_factory
from app.services import catalogue_import
from app.services.catalogue import DestinationQuery, query_terms, search_destinations
from app.services.catalogue_csv import LEGACY_CHILLU_TO_ATOMIC, canonicalise_legacy_chillus
from app.services.catalogue_import import ImportResult, plan_lines, run_import
from tests.catalogue_fixtures import CATEGORIES, destination, hours, write_catalogue
from tests.conftest import sqlite_url

TODAY = date(2026, 11, 24)


def run(engine: Engine, data_dir: Path, **options: Any) -> ImportResult:
    return run_import(create_session_factory(engine), data_dir, today=TODAY, **options)


def codes(result: ImportResult, severity: str | None = None) -> list[str]:
    return result.issues.codes(severity)


def errors_for(result: ImportResult, code: str) -> list[Any]:
    return [i for i in result.issues.items if i.code == code]


def load(engine: Engine, slug: str) -> Destination | None:
    with create_session_factory(engine)() as session:
        return session.scalar(select(Destination).where(Destination.slug == slug))


def snapshot(engine: Engine) -> dict[str, list[tuple]]:
    with engine.connect() as connection:
        return {
            table: connection.execute(text(f"SELECT * FROM {table} ORDER BY 1, 2")).fetchall()
            for table in (
                "categories",
                "destinations",
                "destination_categories",
                "destination_opening_hours",
            )
        }


def stored_hours(engine: Engine, slug: str) -> list[tuple[int, time, time]]:
    with create_session_factory(engine)() as session:
        return [
            (h.day_of_week, h.open_time, h.close_time)
            for h in session.scalars(
                select(DestinationOpeningHours)
                .join(Destination)
                .where(Destination.slug == slug)
                .order_by(DestinationOpeningHours.day_of_week, DestinationOpeningHours.open_time)
            )
        ]


def link_codes(engine: Engine, slug: str) -> set[str]:
    with create_session_factory(engine)() as session:
        return set(
            session.scalars(
                select(Category.code)
                .join(destination_categories, destination_categories.c.category_id == Category.id)
                .join(Destination, Destination.id == destination_categories.c.destination_id)
                .where(Destination.slug == slug)
            )
        )


@pytest.fixture
def data(tmp_path: Path) -> Path:
    return tmp_path / "data"


# =========================================================================== fresh import


def test_fresh_import_creates_everything(db_engine: Engine, data: Path) -> None:
    write_catalogue(
        data,
        [
            destination(
                "synthetic-alpha",
                name="Kōvalam Synthetic",
                category_codes="HERITAGE|MUSEUM",
                location_text="Near the synthetic town",
                description="Line one.\nLine two.",
                opening_hours_status="VERIFIED",
                last_verified_on="2026-11-01",
                entry_fee_status="PAID",
                entry_fee_domestic_adult_inr="20",
                entry_fee_foreign_adult_inr="200",
                typical_visit_minutes="90",
                website_url="https://example.org/alpha",
                source_url="https://example.org/source",
            ),
            destination("synthetic-beta", name="ബീച്ച് Synthetic", district="KOLLAM",
                        latitude="8.900000", longitude="76.600000", category_codes="BEACH"),
        ],
        [hours("synthetic-alpha", 2, "09:00", "13:00"), hours("synthetic-alpha", 2, "14:00", "17:00")],
    )
    result = run(db_engine, data)
    assert result.exit_code == 0, result.issues.items
    assert result.outcome == "applied"
    summary = result.summary
    assert summary["categories_inserted"] == len(CATEGORIES)
    assert summary["destinations_inserted"] == 2
    assert summary["opening_hours_rows_added"] == 2

    alpha = load(db_engine, "synthetic-alpha")
    assert alpha is not None
    assert alpha.name_key == "kovalam synthetic"
    assert alpha.search_text == (
        "kovalam synthetic synthetic test record near the synthetic town line one line two"
    )
    assert alpha.description == "Line one.\nLine two."
    assert alpha.is_active is True
    assert alpha.source_retrieved_on == date(2026, 10, 1)
    assert link_codes(db_engine, "synthetic-alpha") == {"HERITAGE", "MUSEUM"}
    assert stored_hours(db_engine, "synthetic-alpha") == [
        (2, time(9, 0), time(13, 0)),
        (2, time(14, 0), time(17, 0)),
    ]
    beta = load(db_engine, "synthetic-beta")
    assert beta is not None and beta.name_key == "ബീച്ച് synthetic"


def test_new_destination_empty_optional_cells_are_null_never_empty_strings(
    db_engine: Engine, data: Path
) -> None:
    write_catalogue(data, [destination(notes="__CLEAR__")])
    assert run(db_engine, data).exit_code == 0
    with db_engine.connect() as connection:
        row = connection.execute(
            text(
                "SELECT location_text, description, typical_visit_minutes, notes, website_url, "
                "image_ref, image_attribution, image_licence, image_alt_text, image_source_url, "
                "source_url, last_verified_on, entry_fee_domestic_adult_inr FROM destinations"
            )
        ).one()
        assert tuple(row) == (None,) * 13
        for column in ("location_text", "description", "notes", "website_url", "source_url"):
            assert connection.execute(
                text(f"SELECT count(*) FROM destinations WHERE {column} = ''")
            ).scalar() == 0


def test_repeat_import_is_idempotent(db_engine: Engine, data: Path) -> None:
    write_catalogue(
        data,
        [destination(opening_hours_status="UNVERIFIED", notes="__CLEAR__")],
        [hours("synthetic-alpha", 1, "08:00", "12:00")],
    )
    assert run(db_engine, data).exit_code == 0
    before = snapshot(db_engine)
    second = run(db_engine, data, deactivate_missing=True)
    assert second.exit_code == 0
    summary = second.summary
    for key in (
        "categories_inserted",
        "categories_updated",
        "destinations_inserted",
        "destinations_updated",
        "destinations_deactivated",
        "fields_cleared",
        "opening_hours_rows_removed",
        "opening_hours_rows_added",
        "derived_keys_refreshed",
    ):
        assert summary[key] == 0, key
    assert summary["destinations_unchanged"] == 1
    assert snapshot(db_engine) == before  # updated_at included
    assert plan_lines(second.plan) == []  # type: ignore[arg-type]


# =========================================================================== dry run and rollback


def test_dry_run_reports_the_plan_and_writes_nothing(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(notes="Original note.", location_text="Somewhere")])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination(notes="Changed note.", location_text="__CLEAR__")])
    before = snapshot(db_engine)

    dry = run(db_engine, data, dry_run=True)
    assert dry.exit_code == 0 and dry.outcome == "dry_run"
    assert snapshot(db_engine) == before
    lines = plan_lines(dry.plan)  # type: ignore[arg-type]
    assert "UPDATE synthetic-alpha notes: Original note. -> Changed note." in lines
    assert "CLEAR synthetic-alpha location_text: Somewhere -> null" in lines
    assert dry.summary["fields_cleared"] == 1

    real = run(db_engine, data)
    assert plan_lines(real.plan) == lines  # type: ignore[arg-type]
    assert real.summary == dry.summary
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None and stored.notes == "Changed note." and stored.location_text is None


def test_invalid_row_rejects_the_whole_import(db_engine: Engine, data: Path) -> None:
    write_catalogue(
        data,
        [destination("synthetic-alpha"), destination("synthetic-beta", latitude="99.0")],
    )
    before = snapshot(db_engine)
    result = run(db_engine, data)
    assert result.exit_code == 1 and result.outcome == "rejected"
    assert snapshot(db_engine) == before
    [issue] = errors_for(result, "INVALID_COORDINATE") or errors_for(result, "OUTSIDE_KERALA")
    assert (issue.file, issue.line, issue.column) == ("destinations.csv", 3, "latitude")


def test_database_failure_mid_write_rolls_everything_back(
    db_engine: Engine, data: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    write_catalogue(data, [destination("synthetic-alpha")])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(
        data, [destination("synthetic-alpha", notes="Changed"), destination("synthetic-beta")]
    )
    before = snapshot(db_engine)
    real_keys = catalogue_import.destination_keys

    def failing_keys(row_id: int, slug: str, *args: Any) -> tuple[str, str]:
        if slug == "synthetic-beta":
            return "", ""  # violates ck_destinations_name_key_not_empty
        return real_keys(row_id, slug, *args)

    monkeypatch.setattr(catalogue_import, "destination_keys", failing_keys)
    result = run(db_engine, data)
    assert result.exit_code == 2 and result.outcome == "database_error"
    assert codes(result, "error") == ["DATABASE_ERROR"]
    assert "IntegrityError" in result.issues.items[-1].message
    assert snapshot(db_engine) == before


# =========================================================================== patch semantics


def test_empty_keeps_populated_replaces_clear_clears(db_engine: Engine, data: Path) -> None:
    write_catalogue(
        data,
        [destination(notes="Keep me", description="Old description", website_url="https://example.org/x")],
    )
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination(description="New description", website_url="__CLEAR__")])
    result = run(db_engine, data)
    assert result.exit_code == 0
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None
    assert stored.notes == "Keep me"  # empty cell: kept
    assert stored.description == "New description"  # populated: replaced
    assert stored.website_url is None  # __CLEAR__: cleared
    [info] = errors_for(result, "DB_ONLY_VALUES")
    assert info.severity == "info"
    assert "notes=Keep me" in info.message


def test_clear_on_new_destination_is_null(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(description="__CLEAR__", typical_visit_minutes="__CLEAR__")])
    assert run(db_engine, data).exit_code == 0
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None and stored.description is None and stored.typical_visit_minutes is None


@pytest.mark.parametrize(
    ("overrides", "column", "code"),
    [
        ({"notes": "See __CLEAR__ here"}, "notes", "RESERVED_TOKEN"),
        ({"notes": "__clear__"}, "notes", "RESERVED_TOKEN"),
        ({"name": "__CLEAR__"}, "name", "RESERVED_TOKEN"),
        ({"short_description": "__CLEAR__"}, "short_description", "RESERVED_TOKEN"),
        ({"source_retrieved_on": "__CLEAR__"}, "source_retrieved_on", "CLEAR_NOT_ALLOWED"),
        ({"is_active": "__CLEAR__"}, "is_active", "CLEAR_NOT_ALLOWED"),
    ],
)
def test_reserved_token_is_never_content(
    db_engine: Engine, data: Path, overrides: dict[str, str], column: str, code: str
) -> None:
    write_catalogue(data, [destination(**overrides)])
    result = run(db_engine, data)
    assert result.exit_code == 1
    assert [(i.code, i.column) for i in result.issues.items if i.severity == "error"][:1] == [
        (code, column)
    ]


def test_reserved_token_rejected_in_categories_and_hours(db_engine: Engine, data: Path) -> None:
    categories = [dict(CATEGORIES[1], name="__CLEAR__")]
    write_catalogue(
        data,
        [destination(opening_hours_status="UNVERIFIED")],
        [hours("synthetic-alpha", 1, "__CLEAR__", "10:00")],
        categories,
    )
    result = run(db_engine, data)
    assert {(i.file, i.code) for i in result.issues.items if i.severity == "error"} >= {
        ("categories.csv", "RESERVED_TOKEN"),
        ("destination_opening_hours.csv", "RESERVED_TOKEN"),
    }


# =========================================================================== image group

IMAGE = {
    "image_ref": "synthetic/alpha.jpg",
    "image_attribution": "Synthetic photographer",
    "image_licence": "CC-BY-4.0",
    "image_alt_text": "A synthetic test image",
    "image_source_url": "https://example.org/image-page",
}


def test_image_group_replace_keep_and_clear(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(**IMAGE)])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination()])  # all five empty: kept
    assert run(db_engine, data).exit_code == 0
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None and stored.image_ref == "synthetic/alpha.jpg"

    write_catalogue(data, [destination(image_ref="__CLEAR__", image_licence="__CLEAR__")])
    result = run(db_engine, data)
    assert result.exit_code == 0
    assert result.summary["fields_cleared"] == 5
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None
    assert [getattr(stored, name) for name in IMAGE] == [None] * 5


@pytest.mark.parametrize(
    "overrides",
    [
        {"image_ref": "synthetic/a.jpg"},
        {**IMAGE, "image_alt_text": ""},
        {"image_attribution": "__CLEAR__"},
        {**IMAGE, "image_ref": "__CLEAR__"},
    ],
)
def test_partial_image_group_is_rejected(db_engine: Engine, data: Path, overrides: dict[str, str]) -> None:
    write_catalogue(data, [destination(**overrides)])
    result = run(db_engine, data)
    assert "IMAGE_GROUP_INCOMPLETE" in codes(result, "error")


@pytest.mark.parametrize(
    ("image_ref", "code"),
    [
        ("https://example.org/a.jpg", "IMAGE_REF_NOT_RELATIVE"),
        ("//cdn.example.org/a.jpg", "IMAGE_REF_NOT_RELATIVE"),
        ("https://lh3.googleusercontent.com/a.jpg", "IMAGE_REF_NOT_RELATIVE"),
        ("/absolute/a.jpg", "INVALID_IMAGE_REF"),
        ("../escape/a.jpg", "INVALID_IMAGE_REF"),
        ("Upper/a.jpg", "INVALID_IMAGE_REF"),
        ("a\\b.jpg", "INVALID_IMAGE_REF"),
        ("a.gif", "INVALID_IMAGE_REF"),
        ("a.jpg?x=1", "INVALID_IMAGE_REF"),
        # Schemes and authorities in every spelling.
        ("javascript:alert(1)//a.jpg", "IMAGE_REF_NOT_RELATIVE"),
        ("data:image/png;base64,AAAA.png", "IMAGE_REF_NOT_RELATIVE"),
        ("file:///etc/a.jpg", "IMAGE_REF_NOT_RELATIVE"),
        ("C:/images/a.jpg", "IMAGE_REF_NOT_RELATIVE"),
        ("c:a.jpg", "IMAGE_REF_NOT_RELATIVE"),
        ("HTTPS://example.org/a.jpg", "IMAGE_REF_NOT_RELATIVE"),
        # Absolute paths and traversal.
        ("/etc/passwd.jpg", "INVALID_IMAGE_REF"),
        ("a/../../b.jpg", "INVALID_IMAGE_REF"),
        ("a/./b.jpg", "INVALID_IMAGE_REF"),
        ("./a.jpg", "INVALID_IMAGE_REF"),
        ("..", "INVALID_IMAGE_REF"),
        ("a//b.jpg", "INVALID_IMAGE_REF"),
        ("a/", "INVALID_IMAGE_REF"),
        # Backslashes (Windows and UNC paths; browsers treat "\" as "/").
        ("..\\a.jpg", "INVALID_IMAGE_REF"),
        ("\\\\server\\share\\a.jpg", "INVALID_IMAGE_REF"),
        ("a\\..\\..\\b.jpg", "INVALID_IMAGE_REF"),
        # Percent-encoding, query, fragment.
        ("%2e%2e/a.jpg", "INVALID_IMAGE_REF"),
        ("a%2fb.jpg", "INVALID_IMAGE_REF"),
        ("..%5ca.jpg", "INVALID_IMAGE_REF"),
        ("a.jpg#fragment", "INVALID_IMAGE_REF"),
        ("a.jpg?", "INVALID_IMAGE_REF"),
        # Disallowed types, case, look-alikes and shapes.
        ("a.svg", "INVALID_IMAGE_REF"),
        ("a.jpg.exe", "INVALID_IMAGE_REF"),
        ("a.JPG", "INVALID_IMAGE_REF"),
        ("\uff41.jpg", "INVALID_IMAGE_REF"),  # full-width "a"
        ("a\u2215b.jpg", "INVALID_IMAGE_REF"),  # division slash look-alike
        ("a .jpg", "INVALID_IMAGE_REF"),
        (".jpg", "INVALID_IMAGE_REF"),
        ("a." + "b" * 600 + ".jpg", "TOO_LONG"),
    ],
)
def test_image_ref_must_be_a_relative_path(
    db_engine: Engine, data: Path, image_ref: str, code: str
) -> None:
    write_catalogue(data, [destination(**{**IMAGE, "image_ref": image_ref})])
    assert code in codes(run(db_engine, data), "error")


@pytest.mark.parametrize("image_ref", ["a.jpg", "a-b_c/d1/e.webp", "x/y/z.jpeg", "2026/p.png"])
def test_valid_image_refs_are_accepted(db_engine: Engine, data: Path, image_ref: str) -> None:
    write_catalogue(data, [destination(**{**IMAGE, "image_ref": image_ref})])
    assert run(db_engine, data).exit_code == 0


def test_no_accepted_image_ref_can_leave_the_storage_namespace() -> None:
    """Property check over 50,000 hostile random strings (fixed seed): whatever the
    validator accepts, joined to the base by URL rules, stays strictly under the base
    path on the same origin, with no dot segments, escapes, query or fragment."""
    import random
    from urllib.parse import urljoin, urlsplit

    from app.services.catalogue_csv import CellError, is_valid_image_ref, parse_image_ref

    base = "https://images.example.org/destination-images"
    alphabet = "ab0_-./\\:%?#@ ~jpgewbn" + "∕．"
    rng = random.Random(1404)
    accepted = 0
    for _ in range(50_000):
        candidate = "".join(rng.choice(alphabet) for _ in range(rng.randint(1, 14)))
        candidate += rng.choice(["", ".jpg", ".png", ".webp"])
        try:
            parse_image_ref(candidate)
        except CellError:
            assert not is_valid_image_ref(candidate)
            continue
        accepted += 1
        resolved = urljoin(base + "/", candidate)
        assert resolved == f"{base}/{candidate}"
        parts = urlsplit(resolved)
        assert (parts.scheme, parts.netloc) == ("https", "images.example.org")
        assert parts.path.startswith("/destination-images/")
        assert not parts.query and not parts.fragment
        segments = parts.path.split("/")[2:]
        assert all(segment not in ("", ".", "..") for segment in segments)
        assert not any(char in candidate for char in "\\%:?#@")
    assert accepted > 100  # the property was actually exercised


# =========================================================================== effective record


def test_fee_status_change_requires_clearing_stored_amounts(db_engine: Engine, data: Path) -> None:
    write_catalogue(
        data,
        [destination(entry_fee_status="PAID", entry_fee_domestic_adult_inr="10",
                     entry_fee_foreign_adult_inr="50")],
    )
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination(entry_fee_status="FREE")])
    result = run(db_engine, data)
    assert codes(result, "error") == ["FEE_AMOUNTS_REQUIRE_CLEAR"] * 2
    write_catalogue(
        data,
        [destination(entry_fee_status="FREE", entry_fee_domestic_adult_inr="__CLEAR__",
                     entry_fee_foreign_adult_inr="__CLEAR__")],
    )
    assert run(db_engine, data).exit_code == 0


def test_fee_amount_with_non_paid_status_is_rejected(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(entry_fee_status="FREE", entry_fee_domestic_adult_inr="10")])
    assert codes(run(db_engine, data), "error") == ["FEE_AMOUNT_NOT_ALLOWED"]


def test_verified_requires_a_verification_date(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(opening_hours_status="VERIFIED")],
                    [hours("synthetic-alpha", 1, "09:00", "10:00")])
    assert codes(run(db_engine, data), "error") == ["VERIFIED_REQUIRES_DATE"]
    write_catalogue(data, [destination(opening_hours_status="VERIFIED", last_verified_on="2026-11-01")],
                    [hours("synthetic-alpha", 1, "09:00", "10:00")])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination(opening_hours_status="VERIFIED", last_verified_on="__CLEAR__")])
    result = run(db_engine, data)
    assert codes(result, "error") == ["VERIFIED_REQUIRES_DATE"]
    assert "cannot be cleared" in result.issues.items[0].message


def test_source_retrieved_on_required_on_create_and_preserved_after(
    db_engine: Engine, data: Path
) -> None:
    write_catalogue(data, [destination(source_retrieved_on="")])
    assert codes(run(db_engine, data), "error") == ["SOURCE_RETRIEVED_ON_REQUIRED"]
    write_catalogue(data, [destination()])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination(source_retrieved_on="")])
    result = run(db_engine, data)
    assert result.exit_code == 0
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None and stored.source_retrieved_on == date(2026, 10, 1)


def test_legacy_record_without_retrieval_date_warns(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination()])
    assert run(db_engine, data).exit_code == 0
    with db_engine.begin() as connection:
        connection.execute(text("UPDATE destinations SET source_retrieved_on = NULL"))
    write_catalogue(data, [destination(source_retrieved_on="")])
    result = run(db_engine, data)
    assert result.exit_code == 0
    assert "SOURCE_RETRIEVED_ON_MISSING" in codes(result, "warning")
    assert run(db_engine, data, strict=True).exit_code == 1


# =========================================================================== opening hours


def test_hours_rows_replace_the_stored_set_and_no_rows_keep_it(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(opening_hours_status="UNVERIFIED")],
                    [hours("synthetic-alpha", 1, "09:00", "12:00"), hours("synthetic-alpha", 3, "09:00", "12:00")])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination(opening_hours_status="UNVERIFIED")],
                    [hours("synthetic-alpha", 1, "09:00", "13:00")])
    result = run(db_engine, data)
    assert result.summary["opening_hours_rows_removed"] == 2
    assert stored_hours(db_engine, "synthetic-alpha") == [(1, time(9), time(13))]

    write_catalogue(data, [destination(opening_hours_status="UNVERIFIED")])
    result = run(db_engine, data)
    assert result.exit_code == 0
    assert "HOURS_PRESERVED" in codes(result, "info")
    assert stored_hours(db_engine, "synthetic-alpha") == [(1, time(9), time(13))]


@pytest.mark.parametrize("new_status", ["UNKNOWN", "ALWAYS_OPEN"])
def test_status_change_removes_hours_and_dry_run_lists_each_row(
    db_engine: Engine, data: Path, new_status: str
) -> None:
    write_catalogue(
        data,
        [destination(opening_hours_status="VERIFIED", last_verified_on="2026-11-01")],
        [hours("synthetic-alpha", 1, "09:00", "12:00"), hours("synthetic-alpha", 1, "13:00", "17:00")],
    )
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination(opening_hours_status=new_status, last_verified_on="2026-11-01")])
    dry = run(db_engine, data, dry_run=True)
    assert dry.exit_code == 0
    lines = plan_lines(dry.plan)  # type: ignore[arg-type]
    reason = f"(status changed to {new_status})"
    assert f"REMOVE HOURS synthetic-alpha day 1 09:00-12:00 {reason}" in lines
    assert f"REMOVE HOURS synthetic-alpha day 1 13:00-17:00 {reason}" in lines
    assert dry.plan is not None and dry.plan.destinations[0].hours_removal_reason == "STATUS_CHANGE"
    assert len(stored_hours(db_engine, "synthetic-alpha")) == 2  # dry run wrote nothing
    summary = run(db_engine, data).summary
    assert summary["opening_hours_rows_removed"] == 2
    assert summary["opening_hours_rows_removed_by_status_change"] == 2
    assert summary["opening_hours_rows_replaced_by_hours_file"] == 0
    assert stored_hours(db_engine, "synthetic-alpha") == []


def test_replaced_hours_are_reported_separately_from_status_change_removals(
    db_engine: Engine, data: Path
) -> None:
    write_catalogue(
        data,
        [
            destination("synthetic-alpha", opening_hours_status="UNVERIFIED"),
            destination("synthetic-beta", opening_hours_status="UNVERIFIED", latitude="10.5"),
        ],
        [hours("synthetic-alpha", 1, "09:00", "12:00"), hours("synthetic-beta", 2, "10:00", "11:00")],
    )
    assert run(db_engine, data).exit_code == 0
    write_catalogue(
        data,
        [
            destination("synthetic-alpha", opening_hours_status="UNVERIFIED"),
            destination("synthetic-beta", opening_hours_status="UNKNOWN", latitude="10.5"),
        ],
        [hours("synthetic-alpha", 1, "09:00", "13:00")],
    )
    result = run(db_engine, data, dry_run=True)
    lines = plan_lines(result.plan)  # type: ignore[arg-type]
    assert (
        "REMOVE HOURS synthetic-alpha day 1 09:00-12:00 (replaced by destination_opening_hours.csv)"
        in lines
    )
    assert "ADD HOURS synthetic-alpha day 1 09:00-13:00" in lines
    assert "REMOVE HOURS synthetic-beta day 2 10:00-11:00 (status changed to UNKNOWN)" in lines
    summary = result.summary
    assert summary["opening_hours_rows_removed"] == 2
    assert summary["opening_hours_rows_removed_by_status_change"] == 1
    assert summary["opening_hours_rows_replaced_by_hours_file"] == 1
    report = catalogue_import.result_as_dict(result)["plan"]["destinations"]
    assert [d["opening_hours_removal_reason"] for d in report] == ["REPLACED", "STATUS_CHANGE"]


@pytest.mark.parametrize("status", ["UNKNOWN", "ALWAYS_OPEN"])
def test_hours_rows_for_unknown_or_always_open_are_rejected(
    db_engine: Engine, data: Path, status: str
) -> None:
    write_catalogue(data, [destination(opening_hours_status=status)],
                    [hours("synthetic-alpha", 1, "09:00", "12:00")])
    result = run(db_engine, data)
    [issue] = result.issues.items
    assert (issue.code, issue.file, issue.line) == (
        "HOURS_NOT_ALLOWED_FOR_STATUS", "destination_opening_hours.csv", 2,
    )


@pytest.mark.parametrize(
    ("rows", "code"),
    [
        ([("09:00", "12:00"), ("11:00", "14:00")], "HOURS_OVERLAP"),
        ([("09:00", "12:00"), ("12:00", "14:00")], "HOURS_OVERLAP"),  # touching
        ([("09:00", "12:00"), ("09:00", "12:00")], "DUPLICATE_ROW"),
        ([("06:00", "07:00"), ("08:00", "09:00"), ("10:00", "11:00"), ("12:00", "13:00"),
          ("14:00", "15:00")], "TOO_MANY_PERIODS"),
        ([("12:00", "09:00")], "OPEN_NOT_BEFORE_CLOSE"),
        ([("12:00", "12:00")], "OPEN_NOT_BEFORE_CLOSE"),
        ([("24:00", "12:00")], "INVALID_TIME"),
        ([("9:00", "12:00")], "INVALID_TIME"),
    ],
)
def test_invalid_hours(db_engine: Engine, data: Path, rows: list[tuple[str, str]], code: str) -> None:
    write_catalogue(data, [destination(opening_hours_status="UNVERIFIED")],
                    [hours("synthetic-alpha", 2, o, c) for o, c in rows])
    assert code in codes(run(db_engine, data), "error")


def test_hours_for_unknown_slug_and_bad_day(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(opening_hours_status="UNVERIFIED")],
                    [hours("synthetic-nowhere", 1, "09:00", "10:00"), hours("synthetic-alpha", 8, "09:00", "10:00")])
    assert set(codes(run(db_engine, data), "error")) == {"HOURS_UNKNOWN_SLUG", "OUT_OF_RANGE"}


def test_verified_or_unverified_without_periods_warns(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [
        destination("synthetic-alpha", opening_hours_status="VERIFIED", last_verified_on="2026-11-01"),
        destination("synthetic-beta", opening_hours_status="UNVERIFIED", latitude="10.5"),
    ])
    result = run(db_engine, data)
    assert result.exit_code == 0
    assert set(codes(result, "warning")) == {"HOURS_VERIFIED_NO_PERIODS", "HOURS_UNVERIFIED_NO_PERIODS"}


# =========================================================================== missing and deactivation


def test_missing_destination_is_reported_and_left_unchanged(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination("synthetic-alpha"), destination("synthetic-beta", latitude="10.5")])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination("synthetic-alpha")])
    before = snapshot(db_engine)
    result = run(db_engine, data)
    assert result.exit_code == 0
    assert codes(result, "warning") == ["MISSING_FROM_CSV"]
    assert snapshot(db_engine) == before
    assert run(db_engine, data, strict=True).exit_code == 1


def test_deactivate_missing_is_explicit_and_never_deletes(
    db_engine: Engine, data: Path, db_session: Session
) -> None:
    write_catalogue(data, [destination("synthetic-alpha"), destination("synthetic-beta", latitude="10.5")])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination("synthetic-alpha")])
    result = run(db_engine, data, deactivate_missing=True)
    assert result.summary["destinations_deactivated"] == 1
    assert "DEACTIVATE synthetic-beta (missing from destinations.csv)" in plan_lines(result.plan)  # type: ignore[arg-type]
    beta = load(db_engine, "synthetic-beta")
    assert beta is not None and beta.is_active is False  # still present, not deleted
    assert link_codes(db_engine, "synthetic-beta") == {"HERITAGE"}
    again = run(db_engine, data, deactivate_missing=True)
    assert again.summary["destinations_deactivated"] == 0


def test_strict_and_deactivate_missing_cannot_be_combined_usefully(
    db_engine: Engine, data: Path
) -> None:
    """Documented limitation (TECHNICAL_DESIGN §B8.4): a missing destination is a
    MISSING_FROM_CSV warning, and --strict rejects on any warning, so --strict blocks
    exactly the imports --deactivate-missing would act on. Nothing is deactivated."""
    write_catalogue(data, [destination("synthetic-alpha"), destination("synthetic-beta", latitude="10.5")])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination("synthetic-alpha")])
    result = run(db_engine, data, strict=True, deactivate_missing=True)
    assert result.exit_code == 1 and result.outcome == "rejected"
    assert codes(result, "warning") == ["MISSING_FROM_CSV"]
    beta = load(db_engine, "synthetic-beta")
    assert beta is not None and beta.is_active is True


def test_inactive_stays_inactive_until_explicitly_reactivated(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(is_active="false")])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination()])
    result = run(db_engine, data)
    assert "INACTIVE_PRESERVED" in codes(result, "warning")
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None and stored.is_active is False
    write_catalogue(data, [destination(is_active="true")])
    assert run(db_engine, data).exit_code == 0
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None and stored.is_active is True


def test_categories_upserted_and_missing_category_kept(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination()])
    assert run(db_engine, data).exit_code == 0
    renamed = [dict(c, name="Heritage Sites") if c["code"] == "HERITAGE" else c for c in CATEGORIES]
    write_catalogue(data, [destination()], categories=[c for c in renamed if c["code"] != "ADVENTURE"])
    result = run(db_engine, data)
    assert result.exit_code == 0
    assert result.summary["categories_updated"] == 1
    assert "CATEGORY_MISSING_FROM_CSV" in codes(result, "warning")
    with create_session_factory(db_engine)() as session:
        assert session.scalar(select(Category.name).where(Category.code == "HERITAGE")) == "Heritage Sites"
        assert session.scalar(select(func.count()).select_from(Category)) == len(CATEGORIES)


def test_category_links_and_primary_are_replaced_by_the_stated_set(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(category_codes="HERITAGE|MUSEUM")])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination(category_codes="MUSEUM|BEACH")])
    result = run(db_engine, data)
    assert "UPDATE synthetic-alpha category_codes: HERITAGE|MUSEUM -> MUSEUM|BEACH" in plan_lines(result.plan)  # type: ignore[arg-type]
    assert link_codes(db_engine, "synthetic-alpha") == {"MUSEUM", "BEACH"}
    with create_session_factory(db_engine)() as session:
        destination_row = session.scalar(select(Destination))
        assert destination_row is not None and destination_row.primary_category.code == "MUSEUM"


@pytest.mark.parametrize(
    ("category_codes", "code"),
    [
        ("UNKNOWN_CODE", "UNKNOWN_CATEGORY"),
        ("HERITAGE|HERITAGE", "INVALID_CATEGORY_CODES"),
        ("A|B|C|D|E|F", "INVALID_CATEGORY_CODES"),
        ("HERITAGE||MUSEUM", "INVALID_CATEGORY_CODES"),
    ],
)
def test_invalid_category_codes(db_engine: Engine, data: Path, category_codes: str, code: str) -> None:
    write_catalogue(data, [destination(category_codes=category_codes)])
    assert code in codes(run(db_engine, data), "error")


# =========================================================================== provenance and URLs


@pytest.mark.parametrize(
    ("overrides", "code"),
    [
        ({"source_url": "https://www.google.com/maps/place/x"}, "GOOGLE_URL"),
        ({"source_url": "https://maps.google.co.in/x"}, "GOOGLE_URL"),
        ({"source_url": "https://maps.app.goo.gl/abc"}, "GOOGLE_URL"),
        ({"source_url": "https://g.co/kgs/abc"}, "GOOGLE_URL"),
        ({**IMAGE, "image_source_url": "https://lh3.googleusercontent.com/p/x"}, "GOOGLE_URL"),
        ({**IMAGE, "image_source_url": "https://maps.gstatic.com/x"}, "GOOGLE_URL"),
        ({"source_name": "Google Maps"}, "GOOGLE_SOURCE"),
        ({"source_name": "GOOGLE reviews"}, "GOOGLE_SOURCE"),
        ({"source_url": "http://example.org/x"}, "URL_NOT_HTTPS"),
        ({"website_url": "ftp://example.org/x"}, "URL_NOT_HTTPS"),
        ({"source_url": "https://user:pw@example.org/x"}, "INVALID_URL"),
        ({"source_url": "https://exa mple.org/x"}, "INVALID_URL"),
        ({"source_url": "https://example.org/" + "x" * 500}, "TOO_LONG"),
        ({"source_name": ""}, "REQUIRED"),
    ],
)
def test_provenance_rules(db_engine: Engine, data: Path, overrides: dict[str, str], code: str) -> None:
    write_catalogue(data, [destination(**overrides)])
    result = run(db_engine, data)
    assert result.exit_code == 1
    assert code in codes(result, "error")


def test_non_google_hosts_containing_google_are_accepted(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(source_url="https://google.example.org/x",
                                       website_url="https://notgoogle.com/")])
    assert run(db_engine, data).exit_code == 0


# =========================================================================== file format and types


@pytest.mark.parametrize(
    ("overrides", "column", "code"),
    [
        ({"latitude": "10.1234567"}, "latitude", "INVALID_COORDINATE"),
        ({"latitude": "7.9"}, "latitude", "OUTSIDE_KERALA"),
        ({"longitude": "77.7"}, "longitude", "OUTSIDE_KERALA"),
        ({"latitude": "nan"}, "latitude", "INVALID_COORDINATE"),
        ({"typical_visit_minutes": "90.0"}, "typical_visit_minutes", "INVALID_INTEGER"),
        ({"typical_visit_minutes": "9"}, "typical_visit_minutes", "OUT_OF_RANGE"),
        ({"typical_visit_minutes": "601"}, "typical_visit_minutes", "OUT_OF_RANGE"),
        ({"is_active": "TRUE"}, "is_active", "INVALID_BOOLEAN"),
        ({"source_retrieved_on": "2026-11-25"}, "source_retrieved_on", "DATE_IN_FUTURE"),
        ({"last_verified_on": "2026-02-30"}, "last_verified_on", "INVALID_DATE"),
        ({"district": "Ernakulam"}, "district", "INVALID_VALUE"),
        ({"opening_hours_status": "OPEN"}, "opening_hours_status", "INVALID_VALUE"),
        ({"image_licence": "CC-BY-NC-4.0", **{k: v for k, v in IMAGE.items() if k != "image_licence"}},
         "image_licence", "INVALID_VALUE"),
        ({"slug": "Bad_Slug"}, "slug", "INVALID_SLUG"),
        ({"name": "x" * 151}, "name", "TOO_LONG"),
        ({"name": "!!!"}, "name", "NAME_FOLDS_EMPTY"),
        ({"name": "ﬃ" * 150}, "name", "NAME_KEY_TOO_LONG"),
        ({"short_description": "x" * 301}, "short_description", "TOO_LONG"),
        ({"notes": "x" * 2001}, "notes", "TOO_LONG"),
        ({"description": "x" * 5001}, "description", "TOO_LONG"),
        ({"name": "Line\nbreak"}, "name", "NEWLINE_NOT_ALLOWED"),
        ({"name": "Zero​width"}, "name", "FORBIDDEN_CHARACTER"),
        ({"notes": "Bidi ‮ override"}, "notes", "FORBIDDEN_CHARACTER"),
        ({"notes": "Tab\there"}, "notes", "FORBIDDEN_CHARACTER"),
    ],
)
def test_cell_validation(db_engine: Engine, data: Path, overrides: dict[str, str], column: str, code: str) -> None:
    write_catalogue(data, [destination(**overrides)])
    result = run(db_engine, data)
    assert (code, column) in [(i.code, i.column) for i in result.issues.items if i.severity == "error"]


def test_name_folding_to_exactly_300_characters_is_stored_in_full(db_engine: Engine, data: Path) -> None:
    name = "ß" * 150
    write_catalogue(data, [destination(name=name)])
    assert run(db_engine, data).exit_code == 0
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None
    assert stored.name == name and stored.name_key == "ss" * 150 and len(stored.name_key) == 300


def test_cells_are_trimmed_and_nfc_normalised(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(name="  Kōvalam Decomposed  ")])
    assert run(db_engine, data).exit_code == 0
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None and stored.name == "Kōvalam Decomposed"


def test_byte_order_mark_is_accepted(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination()])
    path = data / "destinations.csv"
    path.write_bytes(b"\xef\xbb\xbf" + path.read_bytes())
    assert run(db_engine, data).exit_code == 0


def test_invalid_utf8_names_the_row(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination("synthetic-alpha"), destination("synthetic-beta")])
    path = data / "destinations.csv"
    path.write_bytes(path.read_bytes().replace(b"Synthetic Beta", b"Synthetic \xff"))
    [issue] = run(db_engine, data).issues.items
    assert (issue.code, issue.line) == ("INVALID_UTF8", 3)


def test_header_must_match_exactly(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination()])
    path = data / "destinations.csv"
    content = path.read_text(encoding="utf-8").splitlines()
    content[0] = "id," + content[0].replace(",is_active", "")
    content[1] = "1," + content[1].rsplit(",", 1)[0]
    path.write_text("\n".join(content) + "\n", encoding="utf-8")
    assert set(codes(run(db_engine, data), "error")) == {"UNKNOWN_COLUMN", "MISSING_COLUMN"}


def test_missing_file_and_too_many_rows(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(f"synthetic-{i}", latitude="10.0") for i in range(5001)])
    (data / "destination_opening_hours.csv").unlink()
    result = run(db_engine, data)
    assert set(codes(result, "error")) == {"TOO_MANY_ROWS", "FILE_MISSING"}
    assert result.outcome == "rejected"


def test_malformed_quoting_is_rejected(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination()])
    path = data / "destinations.csv"
    path.write_text(path.read_text(encoding="utf-8") + 'synthetic-x,"unterminated\n', encoding="utf-8")
    assert "MALFORMED_CSV" in codes(run(db_engine, data), "error")


# =========================================================================== duplicates


def test_duplicate_slugs_codes_and_display_orders_are_errors(db_engine: Engine, data: Path) -> None:
    categories = CATEGORIES + [dict(CATEGORIES[0], display_order=99), dict(CATEGORIES[1], code="OTHER")]
    write_catalogue(data, [destination("synthetic-alpha"), destination("synthetic-alpha")], categories=categories)
    result = run(db_engine, data)
    errors = codes(result, "error")
    assert errors.count("DUPLICATE_SLUG") == 2
    assert errors.count("DUPLICATE_CODE") == 2
    assert errors.count("DUPLICATE_DISPLAY_ORDER") == 2


def test_duplicate_name_similar_name_and_nearby_are_warnings(db_engine: Engine, data: Path) -> None:
    write_catalogue(
        data,
        [
            destination("synthetic-a", name="Synthetic Fort", latitude="10.000000"),
            destination("synthetic-b", name="SYNTHETIC FORT", latitude="10.500000"),
            destination("synthetic-c", name="Synthetic Forts", latitude="11.000000"),
            destination("synthetic-d", name="Different Place", district="KOLLAM",
                        latitude="11.000900", longitude="76.000000"),
        ],
    )
    result = run(db_engine, data)
    assert result.exit_code == 0  # warnings do not block
    warnings = codes(result, "warning")
    assert "DUPLICATE_NAME" in warnings
    assert "SIMILAR_NAME" in warnings
    assert "NEARBY_DESTINATIONS" in warnings  # c and d are 100 m apart, different districts
    assert run(db_engine, data, strict=True).exit_code == 1


def test_duplicate_analysis_includes_database_rows_absent_from_the_file(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination("synthetic-a", name="Synthetic Fort")])
    assert run(db_engine, data).exit_code == 0
    write_catalogue(data, [destination("synthetic-b", name="Synthetic Fort", latitude="10.5")])
    assert "DUPLICATE_NAME" in codes(run(db_engine, data), "warning")


# =========================================================================== derived keys


def test_stale_derived_keys_are_refreshed_without_touching_updated_at(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination("synthetic-alpha"), destination("synthetic-beta", latitude="10.5")])
    assert run(db_engine, data).exit_code == 0
    with db_engine.begin() as connection:
        connection.execute(text("UPDATE destinations SET name_key = 'stale', search_text = 'stale'"))
        before = connection.execute(text("SELECT slug, updated_at FROM destinations ORDER BY slug")).fetchall()
    write_catalogue(data, [destination("synthetic-alpha")])  # beta absent from the file
    result = run(db_engine, data)
    assert result.summary["derived_keys_refreshed"] == 2
    assert result.summary["destinations_updated"] == 0
    with db_engine.connect() as connection:
        after = connection.execute(text("SELECT slug, updated_at FROM destinations ORDER BY slug")).fetchall()
        keys = dict(connection.execute(text("SELECT slug, name_key FROM destinations")).fetchall())
    assert after == before
    assert keys == {"synthetic-alpha": fold("Synthetic Alpha"), "synthetic-beta": fold("Synthetic Beta")}


# =========================================================================== CLI


def _cli(monkeypatch: pytest.MonkeyPatch, engine: Engine, *args: str) -> int:
    monkeypatch.setenv("DATABASE_URL", str(engine.url))
    monkeypatch.setattr(catalogue_import, "today_in_kerala", lambda: TODAY)
    return cli.main(list(args))


def test_cli_dry_run_report_and_apply(
    db_engine: Engine, data: Path, tmp_path: Path, monkeypatch: pytest.MonkeyPatch,
    capsys: pytest.CaptureFixture[str],
) -> None:
    write_catalogue(data, [destination(name="മൂന്നാർ Synthetic")])
    report = tmp_path / "report.json"
    assert _cli(monkeypatch, db_engine, "--data-dir", str(data), "--dry-run", "--report", str(report)) == 0
    out = capsys.readouterr().out
    assert "Catalogue import (dry run)" in out
    assert "sha256=" in out and "CREATE synthetic-alpha (line 2)" in out
    assert "nothing was written" in out
    payload = json.loads(report.read_text(encoding="utf-8"))
    assert payload["outcome"] == "dry_run" and payload["summary"]["destinations_inserted"] == 1
    assert len(payload["files"]) == 3 and all(len(f["sha256"]) == 64 for f in payload["files"])
    assert load(db_engine, "synthetic-alpha") is None

    assert _cli(monkeypatch, db_engine, "--data-dir", str(data)) == 0
    assert "Committed." in capsys.readouterr().out
    assert load(db_engine, "synthetic-alpha") is not None


def test_cli_validation_failure_exits_1(
    db_engine: Engine, data: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    write_catalogue(data, [destination(latitude="0")])
    assert _cli(monkeypatch, db_engine, "--data-dir", str(data)) == 1
    out = capsys.readouterr().out
    assert "ERROR   OUTSIDE_KERALA destinations.csv:2 [latitude]" in out
    assert "Rejected: nothing was written." in out


def test_cli_database_failure_exits_2(
    data: Path, tmp_path: Path, monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str]
) -> None:
    write_catalogue(data, [destination()])
    monkeypatch.setenv("DATABASE_URL", sqlite_url(tmp_path / "missing-dir" / "x.db"))
    assert cli.main(["--data-dir", str(data)]) == 2
    assert "DATABASE_ERROR" in capsys.readouterr().out


@pytest.mark.parametrize("argv", [[], ["--data-dir"], ["--data-dir", "does-not-exist"], ["--bogus"]])
def test_cli_usage_errors_exit_3(argv: list[str], monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.chdir(tmp_path)
    with pytest.raises(SystemExit) as info:
        raise SystemExit(cli.main(argv))
    assert info.value.code == 3


def test_import_uses_a_copy_of_a_migrated_database(db_engine: Engine, tmp_path: Path, data: Path) -> None:
    """Sanity: the engine fixture is a private copy; nothing touches backend/dev.db."""
    assert "dev.db" not in str(db_engine.url)
    write_catalogue(data, [destination()])
    shutil.rmtree(data)
    assert run(db_engine, data).outcome == "rejected"


# =========================================================================== Malayalam text

ATOMIC_CHILLU_NAMES = [
    "മൂന്നാർ",  # chillu RR U+0D7C
    "കോവളം ബീച്ച്",  # anusvara, virama
    "തൃശ്ശൂർ",  # vocalic R sign, conjunct, chillu RR
    "ആലപ്പുഴ",
    "കൊച്ചി",  # two-part vowel sign U+0D4A
    "അവൻ ൺ ൽ ൾ ൿ",  # chillus N, NN, L, LL, K
]


@pytest.mark.parametrize("name", ATOMIC_CHILLU_NAMES)
def test_modern_malayalam_names_are_accepted_and_folded_unchanged(
    db_engine: Engine, data: Path, name: str
) -> None:
    write_catalogue(data, [destination(name=name, description=f"{name} — synthetic.")])
    assert run(db_engine, data).exit_code == 0
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None
    assert stored.name == name and stored.name_key == fold(name) == name
    assert stored.search_text.startswith(name)


ZWJ = "‍"
ZWNJ = "‌"
VIRAMA = "്"
ATOMIC_TO_LEGACY = {atomic: legacy for legacy, atomic in LEGACY_CHILLU_TO_ATOMIC.items()}
FREE_TEXT_COLUMNS = ("name", "short_description", "description", "location_text", "notes", "source_name")

# All six chillus, word-final and word-internal.
ATOMIC_TEXT = "മൂന്നാർ അവൻകൾ ൺ ൽ ൾ ൿ"


def to_legacy(text: str) -> str:
    return "".join(ATOMIC_TO_LEGACY.get(char, char) for char in text)


LEGACY_TEXT = to_legacy(ATOMIC_TEXT)


def test_the_six_legacy_sequences_are_exactly_consonant_virama_zwj() -> None:
    expected = {"ണ": "ൺ", "ന": "ൻ", "ര": "ർ",
                "ല": "ൽ", "ള": "ൾ", "ക": "ൿ"}
    assert LEGACY_CHILLU_TO_ATOMIC == {c + VIRAMA + ZWJ: a for c, a in expected.items()}
    assert LEGACY_TEXT.count(ZWJ) == 7 and ZWJ not in ATOMIC_TEXT
    assert canonicalise_legacy_chillus(LEGACY_TEXT) == ATOMIC_TEXT


@pytest.mark.parametrize(
    "text",
    [
        ATOMIC_TEXT,  # already atomic: unchanged (idempotent)
        # Not one of the six sequences: conjunct, virama+ZWNJ, ZWJ without virama,
        # ZWJ before virama, SSA+virama+ZWJ, bare virama.
        "ക്ക ന്‌ ന‍ ന‍് ഷ്‍ ന്",
        "Synthetic Fort, plain ASCII",
    ],
)
def test_canonicalisation_changes_nothing_else(text: str) -> None:
    assert canonicalise_legacy_chillus(text) == text


@pytest.mark.parametrize(("legacy", "atomic"), LEGACY_CHILLU_TO_ATOMIC.items())
def test_each_legacy_chillu_is_stored_atomic_in_every_free_text_field(
    db_engine: Engine, data: Path, legacy: str, atomic: str
) -> None:
    def word(chillu: str) -> str:
        return "അവ" + chillu + "കൾ"

    values = {column: f"{word(legacy)} {column}" for column in FREE_TEXT_COLUMNS}
    categories = [{**CATEGORIES[0], "name": f"Beach {word(legacy)}"}, *CATEGORIES[1:]]
    write_catalogue(data, [destination(**values)], categories=categories)
    result = run(db_engine, data)
    assert result.exit_code == 0
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None
    for column in FREE_TEXT_COLUMNS:
        assert getattr(stored, column) == f"{word(atomic)} {column}", column
    assert stored.name_key == fold(f"{word(atomic)} name")
    assert ZWJ not in stored.search_text and word(atomic) in stored.search_text
    with create_session_factory(db_engine)() as session:
        assert session.scalar(select(Category.name).where(Category.code == "BEACH")) == f"Beach {word(atomic)}"
    infos = errors_for(result, "LEGACY_CHILLU_CANONICALISED")
    assert all(i.severity == "info" for i in infos)  # reported, never blocking (even --strict)
    assert {(i.file, i.column) for i in infos} == {
        ("destinations.csv", column) for column in FREE_TEXT_COLUMNS
    } | {("categories.csv", "name")}
    assert run(db_engine, data, strict=True).exit_code == 0


def test_legacy_and_atomic_input_produce_identical_rows(db_engine: Engine, data: Path) -> None:
    def row(text: str) -> dict[str, str]:
        return destination(name=text, short_description=text, description=text, location_text=text)

    write_catalogue(data, [row(LEGACY_TEXT)])
    assert run(db_engine, data).exit_code == 0
    stored = load(db_engine, "synthetic-alpha")
    assert stored is not None
    assert stored.name == ATOMIC_TEXT and stored.name_key == fold(ATOMIC_TEXT) == ATOMIC_TEXT
    before = snapshot(db_engine)
    # Re-importing the atomic spelling is a no-op: stored text, name_key and search_text match.
    write_catalogue(data, [row(ATOMIC_TEXT)])
    second = run(db_engine, data)
    assert second.exit_code == 0
    assert second.summary["destinations_unchanged"] == 1
    assert second.summary["destinations_updated"] == 0
    assert second.summary["derived_keys_refreshed"] == 0
    assert snapshot(db_engine) == before


@pytest.mark.parametrize(
    ("first", "second"),
    [(ATOMIC_TEXT, ATOMIC_TEXT), (ATOMIC_TEXT, LEGACY_TEXT), (LEGACY_TEXT, ATOMIC_TEXT), (LEGACY_TEXT, LEGACY_TEXT)],
)
def test_duplicate_detection_is_identical_for_legacy_and_atomic_names(
    db_engine: Engine, data: Path, first: str, second: str
) -> None:
    write_catalogue(
        data,
        [destination("synthetic-a", name=first), destination("synthetic-b", name=second, latitude="10.5")],
    )
    result = run(db_engine, data)
    assert result.exit_code == 0
    assert codes(result, "warning") == ["DUPLICATE_NAME"]
    [issue] = errors_for(result, "DUPLICATE_NAME")
    assert "synthetic-a and synthetic-b" in issue.message


@pytest.mark.parametrize("form", ["legacy", "atomic"])
def test_duplicate_detection_against_stored_rows_is_identical(db_engine: Engine, data: Path, form: str) -> None:
    write_catalogue(data, [destination("synthetic-a", name=ATOMIC_TEXT)])
    assert run(db_engine, data).exit_code == 0
    name = LEGACY_TEXT if form == "legacy" else ATOMIC_TEXT
    write_catalogue(data, [destination("synthetic-b", name=name, latitude="10.5")])
    assert sorted(codes(run(db_engine, data), "warning")) == ["DUPLICATE_NAME", "MISSING_FROM_CSV"]


@pytest.mark.parametrize("form", ["legacy", "atomic"])
def test_search_results_are_identical_for_legacy_and_atomic_input(
    db_engine: Engine, data: Path, form: str
) -> None:
    text_in = LEGACY_TEXT if form == "legacy" else ATOMIC_TEXT
    write_catalogue(
        data,
        [
            destination("synthetic-a", name=text_in),
            destination("synthetic-b", description=f"Synthetic. {text_in}", latitude="10.5"),
            destination("synthetic-c", latitude="11.0"),
        ],
    )
    assert run(db_engine, data).exit_code == 0
    with create_session_factory(db_engine)() as session:
        for q in [ATOMIC_TEXT, *ATOMIC_TEXT.split(" "), "അവൻ", "ൻകൾ"]:
            page = search_destinations(session, DestinationQuery(terms=tuple(query_terms(q))), None)
            assert sorted(item.slug for item in page.items) == ["synthetic-a", "synthetic-b"], q


@pytest.mark.parametrize(
    ("column", "value"),
    [
        ("name", "മൂന്നാഷ" + VIRAMA + ZWJ),  # SSA is not one of the six consonants
        ("name", "മൂന്നാര" + VIRAMA + ZWJ + ZWJ),  # legacy chillu plus a stray joiner
        ("description", "അവന" + ZWJ + "കൾ synthetic"),  # ZWJ without virama
        ("description", "ക" + VIRAMA + ZWNJ + "ക synthetic"),  # ZWNJ suppressing a conjunct
        ("location_text", "Near ന" + VIRAMA + ZWNJ),  # virama + ZWNJ, not ZWJ
        ("notes", "ന" + ZWJ + VIRAMA),  # joiner before the virama
        ("source_name", "Synthetic" + ZWNJ + "source"),
        ("short_description", ZWJ),
    ],
)
def test_other_zero_width_joiners_are_rejected_with_a_chillu_hint(
    db_engine: Engine, data: Path, column: str, value: str
) -> None:
    write_catalogue(data, [destination(**{column: value})])
    before = snapshot(db_engine)
    result = run(db_engine, data)
    assert result.exit_code == 1
    [issue] = [i for i in result.issues.items if i.code == "FORBIDDEN_CHARACTER"]
    assert issue.column == column
    assert "six legacy Malayalam chillu sequences" in issue.message
    assert snapshot(db_engine) == before


@pytest.mark.parametrize(
    "char", ["​", "⁠", "﻿", "‎", "‏", "‪", "‮", "⁦", "⁩", "؜"]
)
def test_other_invisible_controls_stay_rejected_in_malayalam_text(
    db_engine: Engine, data: Path, char: str
) -> None:
    write_catalogue(data, [destination(name=f"മൂന്നാർ{char}synthetic")])
    result = run(db_engine, data)
    [issue] = [i for i in result.issues.items if i.code == "FORBIDDEN_CHARACTER"]
    assert f"U+{ord(char):04X}" in issue.message
    assert "chillu" not in issue.message  # the hint is only for ZWJ/ZWNJ
