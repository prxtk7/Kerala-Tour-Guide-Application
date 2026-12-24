"""Planner 1.2 known weekly closures: schema, migration, importer, catalogue API and saved
itineraries.

All destinations and evidence rows are synthetic (DEVELOPMENT_PLAN Q-19). ``synthetic-palace``
copies the shape of a record whose source publishes a Monday closure while its hours stay
UNVERIFIED; ``synthetic-park`` copies the shape of an UNVERIFIED record with no periods.
"""

from __future__ import annotations

import json
import sqlite3
from contextlib import closing
from datetime import date
from pathlib import Path
from typing import Any

import pytest
from alembic import command
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import Engine, select, update
from sqlalchemy.exc import IntegrityError

from app.db.models import Destination, DestinationKnownClosure, Itinerary
from app.db.models.enums import OpeningHoursStatus
from app.db.session import create_db_engine, create_session_factory
from app.planner import DEFAULT_CONFIG
from app.services.catalogue_import import ImportResult, plan_lines, result_as_dict, run_import
from tests.catalogue_fixtures import (
    closure,
    destination,
    evidence,
    hours,
    write_catalogue,
    write_known_closures,
)
from tests.conftest import alembic_config, sqlite_url
from tests.itinerary_support import (
    ITINERARIES,
    RecordingRouting,
    auth,
    body,
    fix_clock,
    generate,
    put_schedule,
    schedule_body,
    seed_category,
    seed_destination,
    token_for,
    use_routing,
)
from tests.test_auth import db

TODAY = date(2026, 12, 23)
PALACE = "synthetic-palace"
PARK = "synthetic-park"
TUE_TO_SUN = range(2, 8)
EVIDENCE = [
    evidence("EV-9001", PALACE, "closures", "PRIMARY"),
    evidence("EV-9002", PALACE, "opening_hours", "CONFLICT"),
    evidence("EV-9003", PALACE, "opening_hours", "ASSESSMENT", "CURATOR_ASSESSMENT"),
    evidence("EV-9004", PALACE, "opening_hours", "LEAD", "OFFICIAL"),
    evidence("EV-9005", PALACE, "coordinates", "PRIMARY"),
    evidence("EV-9006", PARK, "closures", "PRIMARY"),
    evidence("EV-9007", PALACE, "closures", "CROSS_CHECK"),
]


def palace_rows(**overrides: Any) -> list[dict[str, Any]]:
    return [
        destination(PALACE, opening_hours_status="UNVERIFIED", category_codes="MUSEUM", **overrides),
        destination(PARK, opening_hours_status="UNVERIFIED", category_codes="WILDLIFE", latitude="10.3"),
    ]


def palace_hours(days: range = TUE_TO_SUN) -> list[dict[str, Any]]:
    rows = []
    for day in days:
        rows += [hours(PALACE, day, "09:00", "13:00"), hours(PALACE, day, "14:00", "17:00")]
    return rows


def run(engine: Engine, data_dir: Path, **options: Any) -> ImportResult:
    return run_import(create_session_factory(engine), data_dir, today=TODAY, **options)


def stored_closures(engine: Engine) -> list[tuple[str, int, str]]:
    with create_session_factory(engine)() as session:
        return [
            (slug, day, ids)
            for slug, day, ids in session.execute(
                select(Destination.slug, DestinationKnownClosure.day_of_week, DestinationKnownClosure.evidence_ids)
                .join(Destination)
                .order_by(Destination.slug, DestinationKnownClosure.day_of_week)
            )
        ]


def stored_status(engine: Engine, slug: str) -> OpeningHoursStatus:
    with create_session_factory(engine)() as session:
        return session.scalar(select(Destination.opening_hours_status).where(Destination.slug == slug))


def error_codes(result: ImportResult) -> list[str]:
    return result.issues.codes("error")


@pytest.fixture
def data(tmp_path: Path) -> Path:
    return tmp_path / "data"


def load_palace(engine: Engine, data: Path, closures: list[dict[str, Any]] | None = None) -> ImportResult:
    write_catalogue(data, palace_rows(), palace_hours())
    write_known_closures(data, closures if closures is not None else [closure(PALACE, 1, "EV-9001|EV-9002")], EVIDENCE)
    return run(engine, data)


# =========================================================================== importer


def test_import_records_a_known_closure_without_changing_the_hours(db_engine: Engine, data: Path) -> None:
    result = load_palace(db_engine, data)
    assert result.exit_code == 0, result.issues.items
    assert stored_closures(db_engine) == [(PALACE, 1, "EV-9001|EV-9002")]
    assert result.summary["known_closures_added"] == 1
    assert result.summary["opening_hours_rows_added"] == 12
    # A known closure is not a verified schedule: the status stays UNVERIFIED.
    assert stored_status(db_engine, PALACE) is OpeningHoursStatus.UNVERIFIED
    assert "ADD KNOWN CLOSURE synthetic-palace day 1 (EV-9001|EV-9002)" in plan_lines(result.plan)
    report = result_as_dict(result)
    assert [f["name"] for f in report["files"]][-1] == "destination_known_closures.csv"
    palace = next(d for d in report["plan"]["destinations"] if d["slug"] == PALACE)
    assert palace["known_closures_added"] == [{"day_of_week": 1, "evidence_ids": ["EV-9001", "EV-9002"]}]


def test_reimport_is_idempotent_and_an_absent_file_keeps_stored_closures(
    db_engine: Engine, data: Path
) -> None:
    assert load_palace(db_engine, data).exit_code == 0
    again = run(db_engine, data)
    assert again.exit_code == 0 and again.summary["destinations_unchanged"] == 2
    assert again.summary["known_closures_added"] == again.summary["known_closures_removed"] == 0
    (data / "destination_known_closures.csv").unlink()
    without = run(db_engine, data)
    assert without.exit_code == 0
    assert "KNOWN_CLOSURES_PRESERVED" in without.issues.codes("info")
    assert len(result_as_dict(without)["files"]) == 3
    assert stored_closures(db_engine) == [(PALACE, 1, "EV-9001|EV-9002")]


def test_changed_evidence_replaces_the_row_and_clear_removes_it(db_engine: Engine, data: Path) -> None:
    assert load_palace(db_engine, data).exit_code == 0
    write_known_closures(data, [closure(PALACE, 1, "EV-9001|EV-9007")])
    changed = run(db_engine, data)
    assert changed.exit_code == 0, changed.issues.items
    assert changed.summary["known_closures_removed"] == changed.summary["known_closures_added"] == 1
    assert stored_closures(db_engine) == [(PALACE, 1, "EV-9001|EV-9007")]
    write_known_closures(data, [closure(PALACE, "__CLEAR__", "")])
    cleared = run(db_engine, data)
    assert cleared.exit_code == 0, cleared.issues.items
    assert "REMOVE KNOWN CLOSURE synthetic-palace day 1 (EV-9001|EV-9007)" in plan_lines(cleared.plan)
    assert stored_closures(db_engine) == []


def test_status_change_to_unknown_keeps_the_known_closure(db_engine: Engine, data: Path) -> None:
    """Hours rows go with the status; the published closure is independent and stays."""
    assert load_palace(db_engine, data).exit_code == 0
    write_catalogue(data, [destination(PALACE, opening_hours_status="UNKNOWN", category_codes="MUSEUM"),
                           palace_rows()[1]], [])
    (data / "destination_known_closures.csv").unlink()
    result = run(db_engine, data)
    assert result.exit_code == 0, result.issues.items
    assert stored_closures(db_engine) == [(PALACE, 1, "EV-9001|EV-9002")]


def test_dry_run_rolls_back_closures(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, palace_rows(), palace_hours())
    write_known_closures(data, [closure(PALACE, 1, "EV-9001")], EVIDENCE)
    result = run(db_engine, data, dry_run=True)
    assert result.outcome == "dry_run" and result.summary["known_closures_added"] == 1
    assert stored_closures(db_engine) == []


@pytest.mark.parametrize(
    ("closures", "code"),
    [
        ([closure(PALACE, 1, "")], "EVIDENCE_REQUIRED"),
        ([closure(PALACE, 1, "EV-12")], "INVALID_EVIDENCE_ID"),
        ([closure(PALACE, 1, "ev-9001")], "INVALID_EVIDENCE_ID"),
        ([closure(PALACE, 1, "EV-9001|EV-9001")], "INVALID_EVIDENCE_IDS"),
        ([closure(PALACE, 1, "EV-9001|")], "INVALID_EVIDENCE_IDS"),
        ([closure(PALACE, 1, "EV-9999")], "EVIDENCE_NOT_FOUND"),
        ([closure(PALACE, 1, "EV-9006")], "EVIDENCE_OTHER_DESTINATION"),
        ([closure(PALACE, 1, "EV-9005")], "EVIDENCE_WRONG_FIELD"),
        ([closure(PALACE, 1, "EV-9001|EV-9003")], "EVIDENCE_NOT_EXTERNAL"),
        ([closure(PALACE, 1, "EV-9001|EV-9004")], "EVIDENCE_NOT_EXTERNAL"),
        ([closure(PALACE, 1, "EV-9002")], "EVIDENCE_PRIMARY_REQUIRED"),
        ([closure(PALACE, 1, "EV-9002|EV-9007")], "EVIDENCE_PRIMARY_REQUIRED"),
    ],
)
def test_invalid_evidence_references_are_rejected(
    db_engine: Engine, data: Path, closures: list[dict[str, Any]], code: str
) -> None:
    result = load_palace(db_engine, data, closures)
    assert result.outcome == "rejected"
    assert code in error_codes(result)
    assert stored_closures(db_engine) == []


def test_missing_evidence_log_is_rejected(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, palace_rows(), palace_hours())
    write_known_closures(data, [closure(PALACE, 1, "EV-9001")])  # no curation/evidence_log.csv
    result = run(db_engine, data)
    assert result.outcome == "rejected" and "EVIDENCE_LOG_MISSING" in error_codes(result)


def test_ambiguous_evidence_id_in_the_log_is_rejected(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, palace_rows(), palace_hours())
    write_known_closures(data, [closure(PALACE, 1, "EV-9001")], EVIDENCE + [evidence("EV-9001", PARK)])
    result = run(db_engine, data)
    assert "EVIDENCE_ID_DUPLICATED" in result.issues.codes("warning")
    assert "EVIDENCE_NOT_FOUND" in error_codes(result)


@pytest.mark.parametrize(
    ("closures", "code"),
    [
        ([closure(PALACE, 1, "EV-9001"), closure(PALACE, 1, "EV-9007")], "DUPLICATE_CLOSURE_DAY"),
        ([closure(PALACE, 0, "EV-9001")], "OUT_OF_RANGE"),
        ([closure(PALACE, 8, "EV-9001")], "OUT_OF_RANGE"),
        ([closure(PALACE, "Mon", "EV-9001")], "INVALID_INTEGER"),
        ([closure(PALACE, "", "EV-9001")], "REQUIRED"),
        ([closure("synthetic-nowhere", 1, "EV-9001")], "CLOSURE_UNKNOWN_SLUG"),
        ([closure(PALACE, "__CLEAR__", ""), closure(PALACE, 1, "EV-9001")], "CLEAR_WITH_CLOSURES"),
        ([closure(PALACE, "__CLEAR__", "EV-9001")], "CLEAR_WITH_EVIDENCE"),
        ([closure(PALACE, 1, "__CLEAR__")], "RESERVED_TOKEN"),
    ],
)
def test_invalid_closure_rows_are_rejected(
    db_engine: Engine, data: Path, closures: list[dict[str, Any]], code: str
) -> None:
    result = load_palace(db_engine, data, closures)
    assert result.outcome == "rejected"
    assert code in error_codes(result)
    assert stored_closures(db_engine) == []


def test_closure_on_a_day_with_hours_rows_in_the_file_is_rejected(db_engine: Engine, data: Path) -> None:
    result = load_palace(db_engine, data, [closure(PALACE, 2, "EV-9001")])
    assert result.outcome == "rejected"
    conflict = [i for i in result.issues.items if i.code == "KNOWN_CLOSURE_HOURS_CONFLICT"]
    assert conflict and conflict[0].file == "destination_known_closures.csv" and conflict[0].line == 2


def test_closure_on_a_day_with_stored_hours_is_rejected(db_engine: Engine, data: Path) -> None:
    """The hours file has no rows for the palace, so its stored Tuesday rows are kept and the
    new Tuesday closure conflicts with them."""
    assert load_palace(db_engine, data).exit_code == 0
    write_catalogue(data, palace_rows(), [])
    write_known_closures(data, [closure(PALACE, 2, "EV-9001")])
    result = run(db_engine, data)
    assert result.outcome == "rejected" and "KNOWN_CLOSURE_HOURS_CONFLICT" in error_codes(result)
    assert stored_closures(db_engine) == [(PALACE, 1, "EV-9001|EV-9002")]


def test_new_hours_on_a_stored_closure_day_are_rejected(db_engine: Engine, data: Path) -> None:
    assert load_palace(db_engine, data).exit_code == 0
    write_catalogue(data, palace_rows(), palace_hours(range(1, 8)))  # adds Monday rows
    (data / "destination_known_closures.csv").unlink()
    result = run(db_engine, data)
    assert result.outcome == "rejected" and "KNOWN_CLOSURE_HOURS_CONFLICT" in error_codes(result)


def test_always_open_with_a_known_closure_is_rejected(db_engine: Engine, data: Path) -> None:
    write_catalogue(data, [destination(PALACE, opening_hours_status="ALWAYS_OPEN")], [])
    write_known_closures(data, [closure(PALACE, 1, "EV-9001")], EVIDENCE)
    result = run(db_engine, data)
    assert result.outcome == "rejected" and "KNOWN_CLOSURE_STATUS_CONFLICT" in error_codes(result)


@pytest.mark.parametrize("status", ["UNKNOWN", "VERIFIED"])
def test_known_closure_is_accepted_for_unknown_and_verified_hours(
    db_engine: Engine, data: Path, status: str
) -> None:
    extra = {"last_verified_on": "2026-12-01"} if status == "VERIFIED" else {}
    write_catalogue(
        data,
        [destination(PALACE, opening_hours_status=status, **extra)],
        palace_hours() if status == "VERIFIED" else [],
    )
    write_known_closures(data, [closure(PALACE, 1, "EV-9001")], EVIDENCE)
    result = run(db_engine, data)
    assert result.exit_code == 0, result.issues.items
    assert stored_status(db_engine, PALACE).value == status
    assert stored_closures(db_engine) == [(PALACE, 1, "EV-9001")]


def test_existing_destination_and_hours_rows_are_preserved(db_engine: Engine, data: Path) -> None:
    """Adding a closure to an existing catalogue changes nothing else."""
    write_catalogue(data, palace_rows(), palace_hours())
    assert run(db_engine, data).exit_code == 0

    def rows() -> dict[str, list[tuple]]:
        with db_engine.connect() as connection:
            snapshot = {
                table: connection.exec_driver_sql(f"SELECT * FROM {table} ORDER BY 1, 2").fetchall()
                for table in ("destination_categories", "destination_opening_hours")
            }
            columns = [
                row[1]
                for row in connection.exec_driver_sql("PRAGMA table_info(destinations)")
                if row[1] != "updated_at"  # the palace's record is touched by the closure
            ]
            snapshot["destinations"] = connection.exec_driver_sql(
                f"SELECT {', '.join(columns)} FROM destinations ORDER BY id"
            ).fetchall()
            return snapshot

    before = rows()
    write_known_closures(data, [closure(PALACE, 1, "EV-9001|EV-9002")], EVIDENCE)
    result = run(db_engine, data)
    assert result.exit_code == 0, result.issues.items
    assert result.summary["fields_cleared"] == 0 and result.summary["opening_hours_rows_removed"] == 0
    assert rows() == before
    with create_session_factory(db_engine)() as session:
        statuses = {slug: status for slug, status in session.execute(select(Destination.slug, Destination.opening_hours_status))}
    assert statuses == {PALACE: OpeningHoursStatus.UNVERIFIED, PARK: OpeningHoursStatus.UNVERIFIED}


# =========================================================================== database


def test_database_constraints(db_engine: Engine, data: Path) -> None:
    assert load_palace(db_engine, data).exit_code == 0
    factory = create_session_factory(db_engine)
    with factory() as session:
        palace_id = session.scalar(select(Destination.id).where(Destination.slug == PALACE))
    for values in (
        {"destination_id": palace_id, "day_of_week": 1, "evidence_ids": "EV-9007"},  # duplicate day
        {"destination_id": palace_id, "day_of_week": 0, "evidence_ids": "EV-9001"},
        {"destination_id": palace_id, "day_of_week": 8, "evidence_ids": "EV-9001"},
        {"destination_id": palace_id, "day_of_week": 3, "evidence_ids": ""},
    ):
        with factory() as session, pytest.raises(IntegrityError):
            session.add(DestinationKnownClosure(**values))
            session.commit()
    with factory() as session:
        session.delete(session.get(Destination, palace_id))
        session.commit()
    assert stored_closures(db_engine) == []  # ON DELETE CASCADE


def test_migration_adds_only_the_closures_table_and_preserves_every_row(tmp_path: Path, data: Path) -> None:
    path = tmp_path / "migrated.db"
    url = sqlite_url(path)
    config = alembic_config(url)
    command.upgrade(config, "7c1e5a9d2b44")
    # Seeded with SQL: the planner 1.2 importer itself needs the new table (migrate first).
    with closing(sqlite3.connect(path)) as connection:
        connection.execute("PRAGMA foreign_keys=ON")
        connection.executescript(
            """
            INSERT INTO categories (id, code, name, default_visit_minutes) VALUES (1, 'MUSEUM', 'Museum', 60);
            INSERT INTO destinations (id, slug, name, short_description, district, primary_category_id,
                latitude, longitude, opening_hours_status, source_name, name_key, search_text,
                created_at, updated_at)
                VALUES (1, 'synthetic-palace', 'Synthetic Palace', 'Synthetic.', 'ERNAKULAM', 1,
                        10.0, 76.0, 'UNVERIFIED', 'Synthetic fixture', 'synthetic palace',
                        'synthetic palace synthetic', '2027-01-01 00:00:00', '2027-01-01 00:00:00');
            INSERT INTO destination_categories (destination_id, category_id) VALUES (1, 1);
            INSERT INTO destination_opening_hours (destination_id, day_of_week, open_time, close_time)
                VALUES (1, 2, '09:00:00.000000', '13:00:00.000000'),
                       (1, 2, '14:00:00.000000', '17:00:00.000000');
            """
        )
        connection.commit()

    def snapshot() -> dict[str, list[tuple]]:
        with closing(sqlite3.connect(path)) as connection:
            names = [
                row[0]
                for row in connection.execute(
                    "SELECT name FROM sqlite_master WHERE type IN ('table', 'index') "
                    "AND name NOT LIKE 'sqlite_%' AND name != 'alembic_version' ORDER BY name"
                )
            ]
            schema = connection.execute(
                "SELECT name, sql FROM sqlite_master WHERE name != 'destination_known_closures' "
                "AND name NOT LIKE 'sqlite_autoindex_destination_known_closures%' ORDER BY name"
            ).fetchall()
            tables = [n for n in names if connection.execute(
                "SELECT type FROM sqlite_master WHERE name = ?", (n,)).fetchone()[0] == "table"]
            return {"schema": schema} | {
                table: connection.execute(f"SELECT * FROM {table} ORDER BY 1, 2").fetchall()
                for table in tables
                if table != "destination_known_closures"
            }

    before = snapshot()
    command.upgrade(config, "head")
    assert snapshot() == before
    with closing(sqlite3.connect(path)) as connection:
        assert connection.execute("SELECT count(*) FROM destination_known_closures").fetchone() == (0,)
        assert connection.execute("PRAGMA foreign_key_check").fetchall() == []
    command.downgrade(config, "7c1e5a9d2b44")
    assert snapshot() == before
    with closing(sqlite3.connect(path)) as connection:
        assert connection.execute(
            "SELECT count(*) FROM sqlite_master WHERE name = 'destination_known_closures'"
        ).fetchone() == (0,)
    command.upgrade(config, "head")
    assert snapshot() == before


# =========================================================================== catalogue API


def _import_into(settings_url: str, data: Path, closures: list[dict[str, Any]]) -> None:
    engine = create_db_engine(settings_url)
    try:
        write_catalogue(
            data,
            palace_rows() + [destination("synthetic-unknown", latitude="10.6")],
            palace_hours(),
        )
        write_known_closures(data, closures, EVIDENCE)
        result = run(engine, data)
        assert result.exit_code == 0, result.issues.items
    finally:
        engine.dispose()


def _detail(client: TestClient, settings_url: str, slug: str) -> dict[str, Any]:
    engine = create_db_engine(settings_url)
    try:
        with create_session_factory(engine)() as session:
            destination_id = session.scalar(select(Destination.id).where(Destination.slug == slug))
    finally:
        engine.dispose()
    response = client.get(f"/api/v1/destinations/{destination_id}")
    assert response.status_code == 200, response.text
    return response.json()


def test_api_reports_known_closures_separately_from_unverified_hours(
    client: TestClient, settings: Any, data: Path
) -> None:
    _import_into(settings.database_url, data, [closure(PALACE, 1, "EV-9001|EV-9002")])
    palace = _detail(client, settings.database_url, PALACE)
    assert palace["known_closed_days_of_week"] == [1]
    # The unverified schedule is not presented as verified and Monday is not "derived closed".
    assert palace["opening_hours_status"] == "UNVERIFIED"
    assert palace["opening_hours_warning"] == "HOURS_UNVERIFIED"
    assert palace["closed_days_of_week"] is None
    assert len(palace["opening_hours"]) == 12 and {p["day_of_week"] for p in palace["opening_hours"]} == set(
        TUE_TO_SUN
    )
    assert "evidence_ids" not in json.dumps(palace)

    park = _detail(client, settings.database_url, PARK)  # UNVERIFIED, no periods, no closure
    assert (park["known_closed_days_of_week"], park["closed_days_of_week"], park["opening_hours"]) == ([], None, [])
    assert park["opening_hours_warning"] == "HOURS_UNVERIFIED"
    unknown = _detail(client, settings.database_url, "synthetic-unknown")
    assert (unknown["known_closed_days_of_week"], unknown["closed_days_of_week"]) == ([], None)
    assert unknown["opening_hours_warning"] == "HOURS_UNKNOWN"


# =========================================================================== itineraries


@pytest.fixture
def api(app: FastAPI, client: TestClient) -> TestClient:
    use_routing(app, RecordingRouting())
    fix_clock(app)
    seed_category(app)
    return client


def _seed_palace(app: FastAPI, closed: bool = True) -> int:
    periods = [(d, o, c) for d in TUE_TO_SUN for o, c in (("09:00", "13:00"), ("14:00", "17:00"))]
    palace_id = seed_destination(
        app, "palace", 10.01, 76.31, hours_status=OpeningHoursStatus.UNVERIFIED, hours=periods
    )
    if closed:
        with db(app) as session:
            session.add(DestinationKnownClosure(destination_id=palace_id, day_of_week=1, evidence_ids="EV-9001"))
            session.commit()
    return palace_id


def _placed(itinerary: dict[str, Any]) -> dict[int, int]:
    """destination id → day number."""
    return {
        stop["destination"]["id"]: day["day_number"]
        for day in itinerary["days"]
        for stop in day["stops"]
    }


def test_generate_on_a_monday_leaves_the_closed_palace_unscheduled(api: TestClient) -> None:
    palace_id = _seed_palace(api.app)
    park_id = seed_destination(api.app, "park", 10.02, 76.29, hours_status=OpeningHoursStatus.UNVERIFIED)
    token = token_for(api)
    itinerary = generate(api, token, body([palace_id, park_id]))  # Monday 11 January 2027
    assert itinerary["algorithm_version"] == DEFAULT_CONFIG.algorithm_version
    assert itinerary["algorithm_version"].startswith("regret2-lns-1.2+")
    assert _placed(itinerary) == {park_id: 1}
    assert [(u["destination"]["id"], u["reason"]) for u in itinerary["unscheduled"]] == [
        (palace_id, "CLOSED_ON_ALL_TRIP_DAYS")
    ]


def test_generate_monday_to_tuesday_places_the_palace_on_tuesday(api: TestClient) -> None:
    palace_id = _seed_palace(api.app)
    token = token_for(api)
    tuesday = date(2027, 1, 12)
    itinerary = generate(api, token, body([palace_id], end_date=tuesday.isoformat()))
    assert _placed(itinerary) == {palace_id: 2}
    assert itinerary["unscheduled"] == []
    with db(api.app) as session:
        stored = session.scalar(select(Itinerary.algorithm_version).where(Itinerary.id == itinerary["id"]))
    assert stored == DEFAULT_CONFIG.algorithm_version


def test_generate_without_closure_still_treats_missing_monday_hours_as_unknown(api: TestClient) -> None:
    palace_id = _seed_palace(api.app, closed=False)
    token = token_for(api)
    itinerary = generate(api, token, body([palace_id]))
    assert _placed(itinerary) == {palace_id: 1}
    codes = {i["code"] for d in itinerary["days"] for s in d["stops"] for i in s["issues"]}
    assert "HOURS_UNVERIFIED" in codes and "CLOSED_ON_DAY" not in codes


@pytest.mark.parametrize("historical", ["regret2-lns-1.1+f69eb9a7", "regret2-lns-1.0+26392fce"])
def test_saved_itinerary_versions_are_preserved_on_retrieval_and_edit(api: TestClient, historical: str) -> None:
    """A stored 1.0/1.1 itinerary keeps its algorithm_version when it is listed, retrieved and
    edited; an edit onto a known closed Monday is reported, never silently moved."""
    palace_id = _seed_palace(api.app, closed=False)
    park_id = seed_destination(api.app, "park", 10.02, 76.29, hours_status=OpeningHoursStatus.UNVERIFIED)
    token = token_for(api)
    tuesday = date(2027, 1, 12)
    itinerary = generate(api, token, body([palace_id, park_id], end_date=tuesday.isoformat()))
    with db(api.app) as session:
        session.execute(
            update(Itinerary).where(Itinerary.id == itinerary["id"]).values(algorithm_version=historical)
        )
        # The closure becomes known after the itinerary was saved.
        session.add(DestinationKnownClosure(destination_id=palace_id, day_of_week=1, evidence_ids="EV-9001"))
        session.commit()

    listed = api.get(ITINERARIES, headers=auth(token)).json()
    current = api.get(f"{ITINERARIES}/{itinerary['id']}", headers=auth(token)).json()
    assert current["algorithm_version"] == historical
    assert all("algorithm_version" not in item or item["algorithm_version"] == historical for item in listed["items"])

    payload = schedule_body(current)
    stop_of = {stop["destination"]["id"]: stop["stop_id"] for day in current["days"] for stop in day["stops"]}
    stop_of |= {item["destination"]["id"]: item["stop_id"] for item in current["unscheduled"]}
    payload["days"][0]["stop_ids"] = [stop_of[palace_id]]  # Monday
    payload["days"][1]["stop_ids"] = [stop_of[park_id]]
    payload["unscheduled_stop_ids"] = []
    response = put_schedule(api, token, itinerary["id"], payload)
    assert response.status_code == 200, response.text
    edited = response.json()
    assert edited["algorithm_version"] == historical
    assert edited["version"] == current["version"] + 1
    assert _placed(edited) == {palace_id: 1, park_id: 2}
    monday_codes = [i["code"] for i in edited["days"][0]["stops"][0]["issues"]]
    assert "CLOSED_ON_DAY" in monday_codes
    assert edited["feasibility_status"] == "INFEASIBLE"
    with db(api.app) as session:
        stored = session.scalar(select(Itinerary.algorithm_version).where(Itinerary.id == itinerary["id"]))
    assert stored == historical
