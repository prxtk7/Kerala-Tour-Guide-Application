"""Alembic migrations: fresh upgrade, downgrade, re-upgrade and model/migration parity."""

from contextlib import closing
from pathlib import Path

import pytest
from alembic import command
from alembic.autogenerate import compare_metadata
from alembic.runtime.migration import MigrationContext
from alembic.script import ScriptDirectory
from sqlalchemy import create_engine, inspect

from app.db.models import Base
from tests.conftest import alembic_config, sqlite_url

TEN_TABLES = {
    "users",
    "refresh_tokens",
    "user_preferred_categories",
    "categories",
    "destinations",
    "destination_categories",
    "destination_opening_hours",
    "itineraries",
    "itinerary_days",
    "itinerary_stops",
}
# Planner 1.2 adds destination_known_closures (revision b3e9f2a71c58).
ALL_TABLES = TEN_TABLES | {"rate_limit_counters", "destination_known_closures"}

EXPECTED_INDEXES = {
    "refresh_tokens": {"ix_refresh_tokens_family_id", "ix_refresh_tokens_user_id"},
    "destinations": {"ix_destinations_is_active_district", "ix_destinations_is_active_name_key_id"},
    "destination_categories": {"ix_destination_categories_category_id_destination_id"},
    "itineraries": {"ix_itineraries_user_id_created_at"},
    "rate_limit_counters": {"ix_rate_limit_counters_window_end"},
}


def _tables(url: str) -> set[str]:
    engine = create_engine(url)
    try:
        return set(inspect(engine).get_table_names())
    finally:
        engine.dispose()


def _current_revision(url: str) -> str | None:
    engine = create_engine(url)
    try:
        with engine.connect() as connection:
            return MigrationContext.configure(connection).get_current_revision()
    finally:
        engine.dispose()


def test_single_head_revision() -> None:
    script = ScriptDirectory.from_config(alembic_config())
    assert len(script.get_heads()) == 1


def test_fresh_upgrade_creates_all_ten_tables(tmp_path: Path) -> None:
    url = sqlite_url(tmp_path / "fresh.db")
    command.upgrade(alembic_config(url), "head")
    assert _tables(url) == ALL_TABLES | {"alembic_version"}
    head = ScriptDirectory.from_config(alembic_config()).get_current_head()
    assert _current_revision(url) == head


def test_downgrade_then_upgrade_again(tmp_path: Path) -> None:
    url = sqlite_url(tmp_path / "cycle.db")
    config = alembic_config(url)

    command.upgrade(config, "head")
    command.downgrade(config, "base")
    assert _tables(url) == {"alembic_version"}
    assert _current_revision(url) is None

    command.upgrade(config, "head")
    assert _tables(url) == ALL_TABLES | {"alembic_version"}


def test_migration_matches_models(tmp_path: Path) -> None:
    """Autogenerate finds nothing to change: the migration and the models agree."""
    url = sqlite_url(tmp_path / "parity.db")
    command.upgrade(alembic_config(url), "head")
    engine = create_engine(url)
    try:
        with engine.connect() as connection:
            context = MigrationContext.configure(connection, opts={"compare_type": True})
            assert compare_metadata(context, Base.metadata) == []
    finally:
        engine.dispose()


def test_migrated_schema_has_required_indexes_and_constraints(migrated_template: Path) -> None:
    engine = create_engine(sqlite_url(migrated_template))
    try:
        inspector = inspect(engine)
        for table, names in EXPECTED_INDEXES.items():
            assert names <= {index["name"] for index in inspector.get_indexes(table)}

        def uniques(table: str) -> set[tuple[str, ...]]:
            return {tuple(u["column_names"]) for u in inspector.get_unique_constraints(table)}

        assert ("email",) in uniques("users")
        assert ("token_hash",) in uniques("refresh_tokens")
        assert ("code",) in uniques("categories")
        assert ("slug",) in uniques("destinations")
        assert ("destination_id", "day_of_week", "open_time") in uniques("destination_opening_hours")
        assert ("itinerary_id", "day_number") in uniques("itinerary_days")
        assert ("id", "itinerary_id") in uniques("itinerary_days")
        assert ("itinerary_id", "destination_id") in uniques("itinerary_stops")
        assert ("itinerary_day_id", "sequence_number") in uniques("itinerary_stops")

        stop_fks = {
            (tuple(fk["constrained_columns"]), fk["referred_table"], fk["options"].get("ondelete"))
            for fk in inspector.get_foreign_keys("itinerary_stops")
        }
        assert (("itinerary_day_id", "itinerary_id"), "itinerary_days", "CASCADE") in stop_fks
        assert (("itinerary_id",), "itineraries", "CASCADE") in stop_fks
        assert (("destination_id",), "destinations", "RESTRICT") in stop_fks
    finally:
        engine.dispose()


def test_alembic_reads_database_url_from_settings(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    path = tmp_path / "from-settings.db"
    monkeypatch.setenv("DATABASE_URL", sqlite_url(path))
    # No explicit sqlalchemy.url, and no JWT secret: migrations need database settings only.
    command.upgrade(alembic_config(), "head")
    assert path.exists()
    assert ALL_TABLES <= _tables(sqlite_url(path))


# --------------------------------------------------------------------------- audit checks

# Foreign keys whose child-side lookup may scan: RESTRICT checks against catalogue rows
# that are never deleted in normal operation (destinations are deactivated; categories
# are reference data). An index would only add write cost to large, frequently
# rewritten tables (itinerary_stops is rewritten on every schedule save).
ALLOWED_UNINDEXED_FKS = {
    ("destinations", ("primary_category_id",)),
    ("itinerary_stops", ("destination_id",)),
    ("user_preferred_categories", ("category_id",)),
}


def test_foreign_key_child_lookups_use_indexes(migrated_template: Path) -> None:
    """Every CASCADE foreign key is index-assisted, so parent deletes never scan child tables."""
    import sqlite3

    connection = sqlite3.connect(migrated_template)
    try:
        tables = [
            row[0]
            for row in connection.execute(
                "SELECT name FROM sqlite_master WHERE type='table' AND name != 'alembic_version'"
            )
        ]
        scanned = set()
        cascade_fks = 0
        for table in tables:
            groups: dict[int, list[tuple]] = {}
            for fk in connection.execute(f"PRAGMA foreign_key_list({table})"):
                groups.setdefault(fk[0], []).append(fk)
            for rows in groups.values():
                columns = tuple(row[3] for row in sorted(rows, key=lambda r: r[1]))
                where = " AND ".join(f"{column} = ?" for column in columns)
                plan = connection.execute(
                    f"EXPLAIN QUERY PLAN SELECT 1 FROM {table} WHERE {where}", [1] * len(columns)
                ).fetchall()
                details = " ".join(step[3] for step in plan)
                if rows[0][6] == "CASCADE":
                    cascade_fks += 1
                    assert details.startswith("SEARCH"), (table, columns, details)
                if not details.startswith("SEARCH"):
                    scanned.add((table, columns))
        assert cascade_fks == 9  # 8 + destination_known_closures.destination_id (planner 1.2)
        assert scanned == ALLOWED_UNINDEXED_FKS
    finally:
        connection.close()


def test_composite_ownership_foreign_key_has_unique_parent_key(migrated_template: Path) -> None:
    """SQLite/PostgreSQL require a unique index on the referenced (id, itinerary_id) pair."""
    engine = create_engine(sqlite_url(migrated_template))
    try:
        inspector = inspect(engine)
        parent_uniques = {
            tuple(u["column_names"]) for u in inspector.get_unique_constraints("itinerary_days")
        }
        assert ("id", "itinerary_id") in parent_uniques
        composite = [
            fk for fk in inspector.get_foreign_keys("itinerary_stops")
            if fk["constrained_columns"] == ["itinerary_day_id", "itinerary_id"]
        ]
        assert len(composite) == 1
        assert composite[0]["referred_columns"] == ["id", "itinerary_id"]
        # No plain single-column FK from itinerary_day_id remains.
        assert not [
            fk for fk in inspector.get_foreign_keys("itinerary_stops")
            if fk["constrained_columns"] == ["itinerary_day_id"]
        ]
    finally:
        engine.dispose()


def test_identifiers_fit_postgresql_limit(migrated_template: Path) -> None:
    """Names over 63 characters are silently renamed by PostgreSQL, diverging from SQLite."""
    names = [
        str(item.name)
        for table in Base.metadata.tables.values()
        for item in [*table.constraints, *table.indexes]
    ]
    assert names and max(len(name) for name in names) <= 63

    import sqlite3

    connection = sqlite3.connect(migrated_template)
    try:
        schema_sql = " ".join(row[0] for row in connection.execute(
            "SELECT sql FROM sqlite_master WHERE sql IS NOT NULL"
        ))
    finally:
        connection.close()
    import re

    reflected = re.findall(r"CONSTRAINT (\w+)", schema_sql) + re.findall(r"INDEX (\w+)", schema_sql)
    assert reflected and max(len(name) for name in reflected) <= 63


def test_migrations_render_for_postgresql_offline(capsys: pytest.CaptureFixture[str]) -> None:
    """Offline SQL for PostgreSQL renders without a driver and without truncated names."""
    config = alembic_config("postgresql://user@localhost/kerala")
    command.upgrade(config, "head", sql=True)
    sql = capsys.readouterr().out
    assert "CREATE TABLE itinerary_stops" in sql
    assert "uq_destination_opening_hours_destination_day_open" in sql
    assert "FOREIGN KEY(itinerary_day_id, itinerary_id) REFERENCES itinerary_days (id, itinerary_id)" in sql


def test_upgrade_from_initial_revision_preserves_data(tmp_path: Path) -> None:
    """The constraint-rename migration rebuilds the table on SQLite; rows must survive both ways."""
    import sqlite3

    path = tmp_path / "data.db"
    url = sqlite_url(path)
    config = alembic_config(url)
    command.upgrade(config, "1fb36bd5fb6b")

    connection = sqlite3.connect(path)
    connection.executescript(
        """
        INSERT INTO categories (id, code, name, default_visit_minutes) VALUES (1, 'TEST', 'Test', 60);
        INSERT INTO destinations (id, slug, name, short_description, district, primary_category_id,
            latitude, longitude, source_name, created_at, updated_at)
            VALUES (1, 'test-place', 'Test Place', 'Synthetic.', 'ERNAKULAM', 1, 10.0, 76.0,
                    'Test fixture', '2027-01-01 00:00:00', '2027-01-01 00:00:00');
        INSERT INTO destination_categories (destination_id, category_id) VALUES (1, 1);
        INSERT INTO destination_opening_hours (destination_id, day_of_week, open_time, close_time)
            VALUES (1, 1, '09:00:00.000000', '13:00:00.000000'),
                   (1, 1, '14:00:00.000000', '17:00:00.000000');
        """
    )
    connection.commit()
    connection.close()

    def rows() -> list[tuple]:
        with closing(sqlite3.connect(path)) as check:
            return check.execute(
                "SELECT destination_id, day_of_week, open_time, close_time "
                "FROM destination_opening_hours ORDER BY open_time"
            ).fetchall()

    before = rows()
    command.upgrade(config, "head")
    assert rows() == before
    command.downgrade(config, "-1")
    assert rows() == before
    command.upgrade(config, "head")
    assert rows() == before
    with closing(sqlite3.connect(path)) as check:
        assert check.execute("PRAGMA foreign_key_check").fetchall() == []
