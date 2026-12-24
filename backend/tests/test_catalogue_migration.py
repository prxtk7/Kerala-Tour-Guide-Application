"""Phase 1.4 migration (TECHNICAL_DESIGN §B9) on a database that already holds
destinations: data survival through upgrade, downgrade and re-upgrade; backfill equals
the application fold; exact preservation of the table definition; ``alembic check``.

All records are synthetic.
"""

import re
import sqlite3
from collections.abc import Iterator
from contextlib import closing
from pathlib import Path

import pytest
from alembic import command
from alembic.autogenerate import compare_metadata
from alembic.runtime.migration import MigrationContext
from sqlalchemy import create_engine

from app.core.text import build_search_text, fold
from app.db.models import Base
from tests.conftest import alembic_config, sqlite_url

PREVIOUS = "4dbfc1ccb262"
PHASE_1_4 = "7c1e5a9d2b44"
NEW_COLUMNS = {
    "location_text",
    "website_url",
    "image_alt_text",
    "image_source_url",
    "source_retrieved_on",
    "name_key",
    "search_text",
}
LIGATURE_NAME = "ﷺ" * 150  # maximal fold expansion: 2,700 characters

SEED = f"""
INSERT INTO categories (id, code, name, default_visit_minutes, display_order) VALUES
    (1, 'BEACH', 'Beach', 120, 1),
    (2, 'HERITAGE', 'Heritage', 90, 2);
INSERT INTO destinations (id, slug, name, short_description, description, district,
    primary_category_id, latitude, longitude, typical_visit_minutes, opening_hours_status,
    entry_fee_status, entry_fee_domestic_adult_inr, entry_fee_foreign_adult_inr, notes,
    image_ref, image_attribution, image_licence, source_name, source_url, last_verified_on,
    is_active, created_at, updated_at) VALUES
    (1, 'synthetic-kovalam', 'Kōvalam Beach (Synthetic)', 'Synthetic — test record.',
        'A Straße-like ÉDAKKAL description.', 'THIRUVANANTHAPURAM', 1, 8.4, 76.98, 120,
        'VERIFIED', 'PAID', 20, 100, 'Synthetic note', 'beach/a.jpg', 'Test author', 'CC0',
        'Synthetic source', 'https://example.org/a', '2026-10-01', 1,
        '2026-01-01 00:00:00', '2026-01-02 00:00:00'),
    (2, 'synthetic-malayalam', 'ബീച്ച് കൊച്ചി', 'മലയാളം', NULL, 'ERNAKULAM', 2, 9.9, 76.2,
        NULL, 'UNVERIFIED', 'UNKNOWN', NULL, NULL, NULL, NULL, NULL, NULL,
        'Synthetic source', NULL, NULL, 1, '2026-01-01 00:00:00', '2026-01-01 00:00:00'),
    (3, 'synthetic-punctuation', '!!!', '...', NULL, 'KOLLAM', 1, 8.9, 76.6,
        NULL, 'UNKNOWN', 'UNKNOWN', NULL, NULL, NULL, NULL, NULL, NULL,
        'Synthetic source', NULL, NULL, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00'),
    (4, 'synthetic-ligature', '{LIGATURE_NAME}', 'Decomposed Édakkal', NULL, 'WAYANAD',
        2, 11.6, 76.2, 600, 'ALWAYS_OPEN', 'FREE', NULL, NULL, NULL, NULL, NULL, NULL,
        'Synthetic source', NULL, NULL, 1, '2026-01-01 00:00:00', '2026-01-01 00:00:00');
INSERT INTO destination_categories (destination_id, category_id) VALUES
    (1, 1), (1, 2), (2, 2), (3, 1), (4, 2);
INSERT INTO destination_opening_hours (id, destination_id, day_of_week, open_time, close_time)
    VALUES (1, 1, 2, '09:00:00.000000', '13:00:00.000000'),
           (2, 1, 2, '14:00:00.000000', '17:00:00.000000'),
           (3, 2, 5, '10:00:00.000000', '16:00:00.000000');
INSERT INTO users (id, email, password_hash, display_name, created_at, updated_at)
    VALUES (1, 'synthetic@example.test', 'not-a-real-hash', 'Synthetic',
            '2026-01-01 00:00:00', '2026-01-01 00:00:00');
INSERT INTO user_preferred_categories (user_id, category_id) VALUES (1, 2);
INSERT INTO itineraries (id, user_id, title, start_date, end_date, start_location_label,
    start_latitude, start_longitude, trip_style, pace, feasibility_status, algorithm_version,
    created_at, updated_at)
    VALUES (1, 1, 'Synthetic trip', '2027-01-12', '2027-01-13', 'Start', 10.0, 76.0,
            'TOURING', 'MODERATE', 'FEASIBLE', 'test', '2026-01-01 00:00:00',
            '2026-01-01 00:00:00');
INSERT INTO itinerary_days (id, itinerary_id, day_number, date, day_start_time, day_end_time)
    VALUES (1, 1, 1, '2027-01-12', '09:00:00.000000', '18:00:00.000000');
INSERT INTO itinerary_stops (id, itinerary_id, itinerary_day_id, destination_id, priority, status)
    VALUES (1, 1, NULL, 3, 'NORMAL', 'UNSCHEDULED'),
           (2, 1, NULL, 1, 'HIGH', 'UNSCHEDULED');
"""


def _snapshot(path: Path, exclude_columns: set[str] = frozenset()) -> dict[str, list[tuple]]:
    """Every row of every table (except alembic_version), new columns excluded."""
    with closing(sqlite3.connect(path)) as connection:
        tables = [
            row[0]
            for row in connection.execute(
                "SELECT name FROM sqlite_master WHERE type='table' AND name != 'alembic_version' "
                "ORDER BY name"
            )
        ]
        snapshot = {}
        for table in tables:
            columns = [
                row[1]
                for row in connection.execute(f"PRAGMA table_info({table})")
                if row[1] not in exclude_columns
            ]
            snapshot[table] = connection.execute(
                f"SELECT {', '.join(columns)} FROM {table} ORDER BY 1, 2"
            ).fetchall()
        return snapshot


def _upgraded_snapshot(path: Path) -> dict[str, list[tuple]]:
    """Snapshot at head without the Phase 1.4 columns. Later revisions only add tables, which
    must exist and be empty (planner 1.2: destination_known_closures)."""
    snapshot = _snapshot(path, NEW_COLUMNS)
    assert snapshot.pop("destination_known_closures") == []
    return snapshot


def _destination_definition(path: Path) -> set[str]:
    """Column, constraint and index definitions of ``destinations`` as a set of fragments."""
    with closing(sqlite3.connect(path)) as connection:
        rows = connection.execute(
            "SELECT type, sql FROM sqlite_master WHERE tbl_name = 'destinations' AND sql IS NOT NULL"
        ).fetchall()
    fragments: set[str] = set()
    for kind, sql in rows:
        if kind == "table":
            body = sql[sql.index("(") + 1 : sql.rindex(")")]
            fragments |= {part.strip() for part in re.split(r",\s*\n", body)}
        else:
            fragments.add(sql)
    return fragments


def _foreign_key_violations(path: Path) -> list[tuple]:
    with closing(sqlite3.connect(path)) as connection:
        return connection.execute("PRAGMA foreign_key_check").fetchall()


def _derived(path: Path) -> dict[int, tuple[str, str]]:
    with closing(sqlite3.connect(path)) as connection:
        return {
            row[0]: (row[1], row[2])
            for row in connection.execute("SELECT id, name_key, search_text FROM destinations")
        }


@pytest.fixture
def seeded(tmp_path: Path) -> Iterator[tuple[Path, str]]:
    path = tmp_path / "seeded.db"
    url = sqlite_url(path)
    command.upgrade(alembic_config(url), PREVIOUS)
    with closing(sqlite3.connect(path)) as connection:
        connection.execute("PRAGMA foreign_keys=ON")
        connection.executescript(SEED)
        connection.commit()
    yield path, url


def test_upgrade_downgrade_reupgrade_preserves_every_record(seeded: tuple[Path, str]) -> None:
    path, url = seeded
    config = alembic_config(url)
    before = _snapshot(path)
    definition_before = _destination_definition(path)
    assert len(before["destinations"]) == 4  # the database is not empty

    command.upgrade(config, "head")
    assert _upgraded_snapshot(path) == before
    assert _foreign_key_violations(path) == []
    first_keys = _derived(path)

    command.downgrade(config, PREVIOUS)
    assert _snapshot(path) == before
    assert _destination_definition(path) == definition_before
    assert _foreign_key_violations(path) == []

    command.upgrade(config, "head")
    assert _upgraded_snapshot(path) == before
    assert _derived(path) == first_keys
    assert _foreign_key_violations(path) == []


def test_backfill_equals_the_application_fold(seeded: tuple[Path, str]) -> None:
    path, url = seeded
    command.upgrade(alembic_config(url), "head")
    derived = _derived(path)

    assert derived[1] == (
        "kovalam beach synthetic",
        build_search_text(
            "Kōvalam Beach (Synthetic)",
            "Synthetic — test record.",
            None,
            "A Straße-like ÉDAKKAL description.",
        ),
    )
    assert derived[1][1] == "kovalam beach synthetic synthetic test record a strasse like edakkal description"
    assert derived[2] == ("ബീച്ച് കൊച്ചി", "ബീച്ച് കൊച്ചി മലയാളം")
    # Punctuation-only legacy name: fold(slug) fallback, so the CHECKs hold.
    assert derived[3][0] == fold("synthetic-punctuation") == "synthetic punctuation"
    assert derived[3][1] == "synthetic punctuation"
    # Maximal expansion: stored in full, never truncated.
    assert derived[4][0] == fold(LIGATURE_NAME)
    assert len(derived[4][0]) == 2700
    assert derived[4][1] == build_search_text(LIGATURE_NAME, "Decomposed Édakkal", None, None)
    assert derived[4][1].endswith("decomposed edakkal")
    for name_key, search_text in derived.values():
        assert name_key and search_text


def test_new_plain_columns_are_null_for_existing_rows(seeded: tuple[Path, str]) -> None:
    path, url = seeded
    command.upgrade(alembic_config(url), "head")
    with closing(sqlite3.connect(path)) as connection:
        rows = connection.execute(
            "SELECT location_text, website_url, image_alt_text, image_source_url, "
            "source_retrieved_on FROM destinations"
        ).fetchall()
    assert rows == [(None,) * 5] * 4


def test_upgrade_adds_only_the_phase_1_4_definitions(seeded: tuple[Path, str]) -> None:
    path, url = seeded
    before = _destination_definition(path)
    command.upgrade(alembic_config(url), "head")
    after = _destination_definition(path)
    assert before <= after  # every pre-existing column, CHECK, key and index survives
    assert after - before == {
        "location_text VARCHAR(200)",
        "website_url VARCHAR(500)",
        "image_alt_text VARCHAR(200)",
        "image_source_url VARCHAR(500)",
        "source_retrieved_on DATE",
        "name_key TEXT NOT NULL",
        "search_text TEXT NOT NULL",
        "CONSTRAINT ck_destinations_name_key_not_empty CHECK (name_key <> '')",
        "CONSTRAINT ck_destinations_search_text_not_empty CHECK (search_text <> '')",
        "CREATE INDEX ix_destinations_is_active_name_key_id ON destinations (is_active, name_key, id)",
    }


def test_checks_reject_empty_derived_keys_after_upgrade(seeded: tuple[Path, str]) -> None:
    path, url = seeded
    command.upgrade(alembic_config(url), "head")
    with closing(sqlite3.connect(path)) as connection:
        for column in ("name_key", "search_text"):
            with pytest.raises(sqlite3.IntegrityError):
                connection.execute(f"UPDATE destinations SET {column} = '' WHERE id = 1")
            with pytest.raises(sqlite3.IntegrityError):
                connection.execute(f"UPDATE destinations SET {column} = NULL WHERE id = 1")


def test_alembic_check_after_upgrade_on_populated_database(seeded: tuple[Path, str]) -> None:
    path, url = seeded
    config = alembic_config(url)
    command.upgrade(config, "head")
    command.check(config)  # raises if autogenerate would emit any operation
    engine = create_engine(url)
    try:
        with engine.connect() as connection:
            context = MigrationContext.configure(connection, opts={"compare_type": True})
            assert compare_metadata(context, Base.metadata) == []
    finally:
        engine.dispose()


def test_empty_database_upgrade_and_offline_note(capsys: pytest.CaptureFixture[str]) -> None:
    command.upgrade(alembic_config("postgresql://user@localhost/kerala"), f"{PREVIOUS}:head", sql=True)
    sql = capsys.readouterr().out
    assert "ALTER TABLE destinations ADD COLUMN name_key TEXT" in sql
    assert "backfill skipped in offline mode" in sql
    assert "ALTER TABLE destinations ALTER COLUMN name_key SET NOT NULL" in sql
    assert "CREATE INDEX ix_destinations_is_active_name_key_id" in sql
