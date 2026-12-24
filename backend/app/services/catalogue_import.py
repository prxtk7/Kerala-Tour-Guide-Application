"""Catalogue import: merge, validate, plan and apply (TECHNICAL_DESIGN §B8.3–§B8.7).

The importer is an upsert/patch mechanism, not a declarative snapshot: the files state
values to create or change; values the database holds but the files do not state are
kept and reported. Removal is always explicit (``__CLEAR__``, ``is_active = false``,
``--deactivate-missing``, or a status change to ``UNKNOWN``/``ALWAYS_OPEN`` for hours).
Nothing is ever physically deleted except stated category links, opening-hours rows and
known closures (planner 1.2; optional ``destination_known_closures.csv``).

Everything happens in one transaction; ``dry_run`` applies the plan (so database
constraints are exercised) and then rolls back.
"""

from __future__ import annotations

import difflib
import logging
import math
from collections import defaultdict
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, date, datetime, time, timedelta, timezone
from pathlib import Path
from typing import Any

from sqlalchemy import delete, insert, select, update
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.orm import Session

from app.core.text import destination_keys
from app.db.availability import describe as describe_database_error
from app.db.models import (
    Category,
    Destination,
    DestinationKnownClosure,
    DestinationOpeningHours,
    destination_categories,
)
from app.db.models.enums import EntryFeeStatus, OpeningHoursStatus
from app.services.catalogue_csv import (
    CATEGORIES_FILE,
    CATEGORY_COLUMNS,
    DESTINATION_ATTRIBUTES,
    DESTINATION_COLUMNS,
    DESTINATION_SPECS,
    DESTINATIONS_FILE,
    EVIDENCE_LOG_PATH,
    FEE_AMOUNTS,
    HOURS_COLUMNS,
    HOURS_FILE,
    IMAGE_GROUP,
    KNOWN_CLOSURES_COLUMNS,
    KNOWN_CLOSURES_FILE,
    CategoryRow,
    Cell,
    ClosureRow,
    ColumnClass,
    CsvFile,
    DestinationRow,
    HoursRow,
    Issues,
    Kind,
    check_closure_evidence,
    parse_category_rows,
    parse_closure_rows,
    parse_destination_rows,
    parse_hours_rows,
    read_csv,
    read_evidence_log,
    read_optional_csv,
    shorten,
)

logger = logging.getLogger(__name__)

IST = timezone(timedelta(hours=5, minutes=30))
NEARBY_METRES = 200.0
SIMILARITY_THRESHOLD = 0.85
MAX_PERIODS_PER_DAY = 4

HOURS_REMOVED_STATUS_CHANGE = "STATUS_CHANGE"
HOURS_REMOVED_REPLACED = "REPLACED"

EXIT_OK = 0
EXIT_VALIDATION = 1
EXIT_DATABASE = 2
EXIT_USAGE = 3

HoursPeriod = tuple[int, time, time]
# Known weekly closure (planner 1.2): (ISO weekday, pipe-separated evidence IDs).
Closure = tuple[int, str]


def today_in_kerala() -> date:
    return datetime.now(IST).date()


# --------------------------------------------------------------------------- data


@dataclass
class StoredDestination:
    id: int
    slug: str
    values: dict[str, Any]
    primary_code: str
    category_codes: set[str]
    hours: set[HoursPeriod]
    name_key: str
    closures: set[Closure] = field(default_factory=set)


@dataclass(frozen=True, slots=True)
class FieldChange:
    field: str
    old: Any
    new: Any
    cleared: bool = False

    def as_dict(self) -> dict[str, Any]:
        return {
            "field": self.field,
            "old": shorten(self.old) if self.old is not None else None,
            "new": shorten(self.new) if self.new is not None else None,
            "cleared": self.cleared,
        }


@dataclass
class CategoryPlan:
    row: CategoryRow
    existing_id: int | None
    changes: list[FieldChange]

    @property
    def action(self) -> str:
        if self.existing_id is None:
            return "create"
        return "update" if self.changes else "unchanged"


@dataclass
class DestinationPlan:
    row: DestinationRow
    stored: StoredDestination | None
    values: dict[str, Any]
    changes: list[FieldChange]
    category_codes: list[str]
    old_category_codes: list[str] | None
    categories_changed: bool
    hours_removed: list[HoursPeriod]
    hours_added: list[HoursPeriod]
    database_only: list[tuple[str, Any]]
    # Why stored hours rows are removed: STATUS_CHANGE (effective status UNKNOWN or
    # ALWAYS_OPEN, so every stored row goes) or REPLACED (rows in the hours file replace
    # the stored set). None when nothing is removed.
    hours_removal_reason: str | None = None
    # Known weekly closures (planner 1.2). An evidence change on a stored day appears as a
    # removal plus an addition.
    closures_removed: list[Closure] = field(default_factory=list)
    closures_added: list[Closure] = field(default_factory=list)

    @property
    def action(self) -> str:
        if self.stored is None:
            return "create"
        if (
            self.changes
            or self.categories_changed
            or self.hours_removed
            or self.hours_added
            or self.closures_removed
            or self.closures_added
        ):
            return "update"
        return "unchanged"

    @property
    def cleared(self) -> list[FieldChange]:
        return [change for change in self.changes if change.cleared]


@dataclass
class MissingDestination:
    id: int
    slug: str
    is_active: bool
    deactivate: bool


@dataclass
class ImportPlan:
    categories: list[CategoryPlan] = field(default_factory=list)
    destinations: list[DestinationPlan] = field(default_factory=list)
    missing: list[MissingDestination] = field(default_factory=list)
    missing_categories: list[str] = field(default_factory=list)
    derived_refreshed: list[str] = field(default_factory=list)


@dataclass
class ImportResult:
    dry_run: bool
    files: list[CsvFile]
    issues: Issues
    plan: ImportPlan | None
    outcome: str  # "applied" | "dry_run" | "rejected" | "database_error"
    exit_code: int

    @property
    def summary(self) -> dict[str, int]:
        plan = self.plan or ImportPlan()

        def count(items: list[Any], action: str) -> int:
            return sum(1 for item in items if item.action == action)

        return {
            "categories_inserted": count(plan.categories, "create"),
            "categories_updated": count(plan.categories, "update"),
            "categories_unchanged": count(plan.categories, "unchanged"),
            "destinations_inserted": count(plan.destinations, "create"),
            "destinations_updated": count(plan.destinations, "update"),
            "destinations_unchanged": count(plan.destinations, "unchanged"),
            "destinations_deactivated": sum(1 for m in plan.missing if m.deactivate),
            "destinations_missing_from_csv": len(plan.missing),
            "fields_cleared": sum(len(d.cleared) for d in plan.destinations),
            "opening_hours_rows_removed": sum(len(d.hours_removed) for d in plan.destinations),
            "opening_hours_rows_removed_by_status_change": sum(
                len(d.hours_removed)
                for d in plan.destinations
                if d.hours_removal_reason == HOURS_REMOVED_STATUS_CHANGE
            ),
            "opening_hours_rows_replaced_by_hours_file": sum(
                len(d.hours_removed)
                for d in plan.destinations
                if d.hours_removal_reason == HOURS_REMOVED_REPLACED
            ),
            "opening_hours_rows_added": sum(len(d.hours_added) for d in plan.destinations),
            "known_closures_removed": sum(len(d.closures_removed) for d in plan.destinations),
            "known_closures_added": sum(len(d.closures_added) for d in plan.destinations),
            "derived_keys_refreshed": len(plan.derived_refreshed),
            "errors": self.issues.errors,
            "warnings": self.issues.warnings,
        }


# --------------------------------------------------------------------------- entry point


def run_import(
    session_factory: Callable[[], Session],
    data_dir: Path,
    *,
    dry_run: bool = False,
    strict: bool = False,
    deactivate_missing: bool = False,
    today: date | None = None,
    now: Callable[[], datetime] = lambda: datetime.now(UTC),
) -> ImportResult:
    """Run the procedure of §B8.7 steps 1–9 and return the result (no printing)."""
    today = today or today_in_kerala()
    issues = Issues()

    # 1. Read all three files completely, plus the optional known-closures file (planner
    # 1.2), which is listed in the report only when it exists.
    files = [
        read_csv(data_dir / CATEGORIES_FILE, CATEGORY_COLUMNS, issues),
        read_csv(data_dir / DESTINATIONS_FILE, DESTINATION_COLUMNS, issues),
        read_csv(data_dir / HOURS_FILE, HOURS_COLUMNS, issues),
    ]
    categories_file, destinations_file, hours_file = files
    closures_file = read_optional_csv(data_dir / KNOWN_CLOSURES_FILE, KNOWN_CLOSURES_COLUMNS, issues)
    if closures_file is not None:
        files.append(closures_file)

    # 2. Validate every row.
    category_rows = parse_category_rows(categories_file, issues)
    destination_rows = parse_destination_rows(destinations_file, today, issues)
    hours_rows = parse_hours_rows(hours_file, issues)
    closure_rows = parse_closure_rows(closures_file, issues) if closures_file else []
    if not all(file.readable for file in files):
        return ImportResult(dry_run, files, issues, None, "rejected", EXIT_VALIDATION)

    # 3. Validate across files.
    lines_with_errors = {
        (item.file, item.line) for item in issues.items if item.severity == "error"
    }
    _check_categories_file(category_rows, issues)
    duplicate_slugs = _check_destination_slugs(destination_rows, issues)
    _check_category_references(destination_rows, category_rows, issues)
    hours_by_slug = _check_hours(hours_rows, destination_rows, issues)
    closures_by_slug = _check_closures(closure_rows, destination_rows, issues)
    if any(not row.clear for row in closure_rows):
        evidence_log = read_evidence_log(data_dir.joinpath(*EVIDENCE_LOG_PATH), issues)
        if evidence_log is not None:
            for row in closure_rows:
                if not row.clear:
                    check_closure_evidence(row, evidence_log, issues)
    valid_rows = [
        row
        for row in destination_rows
        if (DESTINATIONS_FILE, row.line) not in lines_with_errors
        and row.slug not in duplicate_slugs
    ]

    session = session_factory()
    try:
        # 4. Load the stored catalogue (inside the import transaction).
        stored_categories = {c.code: c for c in session.scalars(select(Category))}
        stored = _load_destinations(session)

        # 5. Effective records; 6. duplicate analysis.
        plan = ImportPlan()
        plan.categories = _plan_categories(category_rows, stored_categories)
        file_codes = {row.code for row in category_rows}
        plan.missing_categories = sorted(set(stored_categories) - file_codes)
        for code in plan.missing_categories:
            issues.warning(
                "CATEGORY_MISSING_FROM_CSV",
                f"Category {code} is in the database but not in {CATEGORIES_FILE}; kept unchanged.",
                file=CATEGORIES_FILE,
            )
        plan.destinations = [
            _plan_destination(
                row,
                stored.get(row.slug),
                hours_by_slug.get(row.slug),
                issues,
                closures_by_slug.get(row.slug),
            )
            for row in valid_rows
        ]
        file_slugs = {row.slug for row in destination_rows}
        for slug in sorted(set(stored) - file_slugs):
            record = stored[slug]
            active = bool(record.values["is_active"])
            plan.missing.append(
                MissingDestination(record.id, slug, active, deactivate_missing and active)
            )
            action = (
                "will be deactivated (--deactivate-missing)"
                if deactivate_missing and active
                else "left unchanged"
            )
            issues.warning(
                "MISSING_FROM_CSV",
                f"Destination {slug} is in the database but not in {DESTINATIONS_FILE}; {action}.",
                file=DESTINATIONS_FILE,
            )
        _duplicate_analysis(plan.destinations, stored, file_slugs, issues)

        # 7. Stop on errors (or warnings with --strict); nothing is written.
        if issues.errors or (strict and issues.warnings):
            session.rollback()
            return ImportResult(dry_run, files, issues, plan, "rejected", EXIT_VALIDATION)

        # 8–9. Apply the plan in one transaction; a dry run rolls back.
        _apply(session, plan, now())
        if dry_run:
            session.rollback()
            outcome = "dry_run"
        else:
            session.commit()
            outcome = "applied"
        return ImportResult(dry_run, files, issues, plan, outcome, EXIT_OK)
    except SQLAlchemyError as exc:
        session.rollback()
        logger.error("Catalogue import database failure: %s", describe_database_error(exc))
        issues.error(
            "DATABASE_ERROR",
            f"Database failure ({describe_database_error(exc)}); nothing was written.",
        )
        return ImportResult(dry_run, files, issues, None, "database_error", EXIT_DATABASE)
    finally:
        session.close()


# --------------------------------------------------------------------------- file-level checks


def _check_categories_file(rows: list[CategoryRow], issues: Issues) -> None:
    for attribute, code in (("code", "DUPLICATE_CODE"), ("display_order", "DUPLICATE_DISPLAY_ORDER")):
        groups: dict[Any, list[CategoryRow]] = defaultdict(list)
        for row in rows:
            groups[getattr(row, attribute)].append(row)
        for value, group in groups.items():
            if len(group) > 1:
                lines = ", ".join(str(row.line) for row in group)
                for row in group:
                    issues.error(
                        code,
                        f"{attribute} {value} appears on lines {lines}.",
                        file=CATEGORIES_FILE, line=row.line, column=attribute,
                    )


def _check_destination_slugs(rows: list[DestinationRow], issues: Issues) -> set[str]:
    groups: dict[str, list[DestinationRow]] = defaultdict(list)
    for row in rows:
        groups[row.slug].append(row)
    duplicates = {slug for slug, group in groups.items() if len(group) > 1}
    for slug in sorted(duplicates):
        lines = ", ".join(str(row.line) for row in groups[slug])
        for row in groups[slug]:
            issues.error(
                "DUPLICATE_SLUG",
                f"Slug {slug} appears on lines {lines}.",
                file=DESTINATIONS_FILE, line=row.line, column="slug",
            )
    return duplicates


def _check_category_references(
    rows: list[DestinationRow], categories: list[CategoryRow], issues: Issues
) -> None:
    known = {row.code for row in categories}
    for row in rows:
        for code in row.category_codes or []:
            if code not in known:
                issues.error(
                    "UNKNOWN_CATEGORY",
                    f"Category code {shorten(code)} is not in {CATEGORIES_FILE}.",
                    file=DESTINATIONS_FILE, line=row.line, column="category_codes",
                )


def _check_hours(
    rows: list[HoursRow], destinations: list[DestinationRow], issues: Issues
) -> dict[str, list[HoursRow]]:
    slugs = {row.slug for row in destinations}
    by_slug: dict[str, list[HoursRow]] = defaultdict(list)
    for row in rows:
        if row.slug not in slugs:
            issues.error(
                "HOURS_UNKNOWN_SLUG",
                f"Destination {row.slug} is not in {DESTINATIONS_FILE}.",
                file=HOURS_FILE, line=row.line, column="destination_slug",
            )
            continue
        by_slug[row.slug].append(row)
    for slug, slug_rows in by_slug.items():
        by_day: dict[int, list[HoursRow]] = defaultdict(list)
        for row in slug_rows:
            by_day[row.day_of_week].append(row)
        for day, day_rows in by_day.items():
            day_rows.sort(key=lambda r: (r.open_time, r.close_time, r.line))
            if len(day_rows) > MAX_PERIODS_PER_DAY:
                issues.error(
                    "TOO_MANY_PERIODS",
                    f"{slug} has more than {MAX_PERIODS_PER_DAY} periods on day {day}.",
                    file=HOURS_FILE, line=day_rows[MAX_PERIODS_PER_DAY].line,
                )
            for previous, current in zip(day_rows, day_rows[1:]):
                if (previous.open_time, previous.close_time) == (current.open_time, current.close_time):
                    issues.error(
                        "DUPLICATE_ROW",
                        f"Duplicate period for {slug} on day {day} (line {previous.line}).",
                        file=HOURS_FILE, line=current.line,
                    )
                elif previous.close_time >= current.open_time:
                    issues.error(
                        "HOURS_OVERLAP",
                        f"Periods for {slug} on day {day} overlap or touch (line {previous.line}).",
                        file=HOURS_FILE, line=current.line,
                    )
    return by_slug


def _check_closures(
    rows: list[ClosureRow], destinations: list[DestinationRow], issues: Issues
) -> dict[str, list[ClosureRow]]:
    """Known-closures file across files: known slugs, one row per weekday, and a clear row
    only on its own."""
    slugs = {row.slug for row in destinations}
    by_slug: dict[str, list[ClosureRow]] = defaultdict(list)
    for row in rows:
        if row.slug not in slugs:
            issues.error(
                "CLOSURE_UNKNOWN_SLUG",
                f"Destination {row.slug} is not in {DESTINATIONS_FILE}.",
                file=KNOWN_CLOSURES_FILE, line=row.line, column="destination_slug",
            )
            continue
        by_slug[row.slug].append(row)
    for slug, slug_rows in by_slug.items():
        clears = [row for row in slug_rows if row.clear]
        if clears and len(slug_rows) > 1:
            for row in clears:
                issues.error(
                    "CLEAR_WITH_CLOSURES",
                    f"A __CLEAR__ row for {slug} must be its only row in {KNOWN_CLOSURES_FILE}.",
                    file=KNOWN_CLOSURES_FILE, line=row.line, column="day_of_week",
                )
        by_day: dict[int, list[ClosureRow]] = defaultdict(list)
        for row in slug_rows:
            if row.day_of_week is not None:
                by_day[row.day_of_week].append(row)
        for day, day_rows in by_day.items():
            if len(day_rows) > 1:
                lines = ", ".join(str(row.line) for row in day_rows)
                for row in day_rows:
                    issues.error(
                        "DUPLICATE_CLOSURE_DAY",
                        f"{slug} has more than one closure row for day {day} (lines {lines}).",
                        file=KNOWN_CLOSURES_FILE, line=row.line, column="day_of_week",
                    )
    return by_slug


# --------------------------------------------------------------------------- loading


def _load_destinations(session: Session) -> dict[str, StoredDestination]:
    codes_by_id = {c.id: c.code for c in session.scalars(select(Category))}
    links: dict[int, set[str]] = defaultdict(set)
    for destination_id, category_id in session.execute(
        select(destination_categories.c.destination_id, destination_categories.c.category_id)
    ):
        links[destination_id].add(codes_by_id[category_id])
    hours: dict[int, set[HoursPeriod]] = defaultdict(set)
    for row in session.execute(
        select(
            DestinationOpeningHours.destination_id,
            DestinationOpeningHours.day_of_week,
            DestinationOpeningHours.open_time,
            DestinationOpeningHours.close_time,
        )
    ):
        hours[row.destination_id].add((row.day_of_week, row.open_time, row.close_time))
    closures: dict[int, set[Closure]] = defaultdict(set)
    for row in session.execute(
        select(
            DestinationKnownClosure.destination_id,
            DestinationKnownClosure.day_of_week,
            DestinationKnownClosure.evidence_ids,
        )
    ):
        closures[row.destination_id].add((row.day_of_week, row.evidence_ids))
    stored: dict[str, StoredDestination] = {}
    for destination in session.scalars(select(Destination)):
        stored[destination.slug] = StoredDestination(
            id=destination.id,
            slug=destination.slug,
            values={name: getattr(destination, name) for name in DESTINATION_ATTRIBUTES},
            primary_code=codes_by_id[destination.primary_category_id],
            category_codes=links[destination.id],
            hours=hours[destination.id],
            name_key=destination.name_key,
            closures=closures[destination.id],
        )
    session.expunge_all()
    return stored


# --------------------------------------------------------------------------- planning


def _plan_categories(rows: list[CategoryRow], stored: dict[str, Category]) -> list[CategoryPlan]:
    plans = []
    for row in rows:
        existing = stored.get(row.code)
        changes = []
        if existing is not None:
            for name in ("name", "default_visit_minutes", "display_order"):
                old, new = getattr(existing, name), getattr(row, name)
                if old != new:
                    changes.append(FieldChange(name, old, new))
        plans.append(CategoryPlan(row, existing.id if existing else None, changes))
    return plans


def _ordered_codes(primary: str, codes: set[str]) -> list[str]:
    return [primary] + sorted(codes - {primary})


def _plan_destination(
    row: DestinationRow,
    stored: StoredDestination | None,
    hour_rows: list[HoursRow] | None,
    issues: Issues,
    closure_rows: list[ClosureRow] | None = None,
) -> DestinationPlan:
    where = {"file": DESTINATIONS_FILE, "line": row.line}
    cells = row.cells
    values: dict[str, Any] = {}
    cleared: set[str] = set()
    preserved: set[str] = set()

    # Image group (atomic): all empty → preserve; all populated → replace;
    # image_ref = __CLEAR__ with the others empty or __CLEAR__ → clear all five.
    group_kinds = [cells[name].kind for name in IMAGE_GROUP]
    group_clear = cells["image_ref"].kind is Kind.CLEAR and all(
        kind in (Kind.EMPTY, Kind.CLEAR) for kind in group_kinds
    )
    if not (
        all(kind is Kind.EMPTY for kind in group_kinds)
        or all(kind is Kind.VALUE for kind in group_kinds)
        or group_clear
    ):
        issues.error(
            "IMAGE_GROUP_INCOMPLETE",
            "image_ref, image_attribution, image_licence, image_alt_text and image_source_url "
            "must be all empty (keep), all filled (replace), or image_ref = __CLEAR__ with the "
            "others empty or __CLEAR__ (clear).",
            column="image_ref", **where,
        )

    for name in DESTINATION_ATTRIBUTES:
        cell: Cell = cells[name]
        column_class = DESTINATION_SPECS[name].column_class
        old = stored.values[name] if stored else None
        if group_clear and name in IMAGE_GROUP:
            values[name] = None
            cleared.add(name)
        elif cell.kind is Kind.VALUE:
            values[name] = cell.value
        elif cell.kind is Kind.CLEAR:
            values[name] = None
            cleared.add(name)
        elif stored is None:  # empty cell on a new destination
            if column_class is ColumnClass.REQUIRED_ON_CREATE:
                issues.error(
                    "SOURCE_RETRIEVED_ON_REQUIRED",
                    "source_retrieved_on is required when a destination is created.",
                    column=name, **where,
                )
            values[name] = True if column_class is ColumnClass.DEFAULTED else None
        else:  # empty cell on an existing destination: keep the stored value
            values[name] = old
            preserved.add(name)

    if stored is not None and "source_retrieved_on" in preserved and values["source_retrieved_on"] is None:
        issues.warning(
            "SOURCE_RETRIEVED_ON_MISSING",
            f"{row.slug} has no source_retrieved_on (record predates the column).",
            column="source_retrieved_on", **where,
        )
    if stored is not None and "is_active" in preserved and values["is_active"] is False:
        issues.warning(
            "INACTIVE_PRESERVED",
            f"{row.slug} is inactive and stays inactive; set is_active=true to reactivate.",
            column="is_active", **where,
        )

    # Validation on the effective record.
    if values["entry_fee_status"] != EntryFeeStatus.PAID:
        for name in FEE_AMOUNTS:
            if values[name] is None:
                continue
            if cells[name].kind is Kind.VALUE:
                issues.error(
                    "FEE_AMOUNT_NOT_ALLOWED",
                    "Fee amounts are allowed only when entry_fee_status is PAID.",
                    column=name, **where,
                )
            else:
                issues.error(
                    "FEE_AMOUNTS_REQUIRE_CLEAR",
                    "The stored fee amount must be cleared with __CLEAR__ when "
                    "entry_fee_status is not PAID.",
                    column=name, **where,
                )
    status = values["opening_hours_status"]
    if status == OpeningHoursStatus.VERIFIED and values["last_verified_on"] is None:
        issues.error(
            "VERIFIED_REQUIRES_DATE",
            "VERIFIED opening hours require last_verified_on"
            + (" (it cannot be cleared)." if "last_verified_on" in cleared else "."),
            column="last_verified_on", **where,
        )

    # Opening hours.
    stored_hours = stored.hours if stored else set()
    file_hours = {(h.day_of_week, h.open_time, h.close_time) for h in hour_rows or []}
    if status in (OpeningHoursStatus.UNKNOWN, OpeningHoursStatus.ALWAYS_OPEN):
        for hour_row in hour_rows or []:
            issues.error(
                "HOURS_NOT_ALLOWED_FOR_STATUS",
                f"{row.slug} has opening_hours_status {status.value}; opening-hours rows are "
                "not allowed.",
                file=HOURS_FILE, line=hour_row.line, column="destination_slug",
            )
        target: set[HoursPeriod] = set()
    elif hour_rows:
        target = file_hours
    else:
        target = set(stored_hours)
        if stored is not None and stored_hours:
            issues.info(
                "HOURS_PRESERVED",
                f"{row.slug}: {len(stored_hours)} stored opening-hours rows kept; the hours "
                "file has no rows for it.",
                **where,
            )
    if status == OpeningHoursStatus.VERIFIED and not target:
        issues.warning(
            "HOURS_VERIFIED_NO_PERIODS",
            f"{row.slug} is VERIFIED with no periods, i.e. closed every day.",
            column="opening_hours_status", **where,
        )
    elif status == OpeningHoursStatus.UNVERIFIED and not target:
        issues.warning(
            "HOURS_UNVERIFIED_NO_PERIODS",
            f"{row.slug} is UNVERIFIED with no periods.",
            column="opening_hours_status", **where,
        )

    # Known weekly closures (planner 1.2): independent of the hours status. Rows in the
    # closures file replace the stored set; a __CLEAR__ row removes it; no rows keep it.
    stored_closures = stored.closures if stored else set()
    if closure_rows and any(r.clear for r in closure_rows):
        target_closures: set[Closure] = set()
    elif closure_rows:
        target_closures = {
            (r.day_of_week, "|".join(r.evidence_ids or ()))
            for r in closure_rows
            if r.day_of_week is not None
        }
    else:
        target_closures = set(stored_closures)
        if stored_closures:
            issues.info(
                "KNOWN_CLOSURES_PRESERVED",
                f"{row.slug}: {len(stored_closures)} stored known closures kept; "
                f"{KNOWN_CLOSURES_FILE} has no rows for it.",
                **where,
            )
    closure_line = {r.day_of_week: r.line for r in closure_rows or [] if r.day_of_week}
    if target_closures and status == OpeningHoursStatus.ALWAYS_OPEN:
        issues.error(
            "KNOWN_CLOSURE_STATUS_CONFLICT",
            f"{row.slug} has opening_hours_status ALWAYS_OPEN and known closures; a destination "
            "open every day cannot have a weekly closure.",
            column="opening_hours_status", **where,
        )
    hour_days = {day for day, _, _ in target}
    for day, _ in sorted(target_closures):
        if day in hour_days:
            closure_where = (
                {"file": KNOWN_CLOSURES_FILE, "line": closure_line[day], "column": "day_of_week"}
                if day in closure_line
                else {"column": "opening_hours_status", **where}
            )
            issues.error(
                "KNOWN_CLOSURE_HOURS_CONFLICT",
                f"{row.slug} has opening-hours rows and a known closure on day {day}.",
                **closure_where,
            )

    # Categories: the row states the full set; the first code is the primary.
    codes = row.category_codes or []
    new_codes = _ordered_codes(codes[0], set(codes)) if codes else []
    old_codes = _ordered_codes(stored.primary_code, stored.category_codes) if stored else None
    categories_changed = stored is None or new_codes != old_codes

    changes: list[FieldChange] = []
    for name in DESTINATION_ATTRIBUTES:
        old = stored.values[name] if stored else None
        new = values[name]
        if stored is None:
            if new is not None:
                changes.append(FieldChange(name, None, new))
        elif old != new:
            changes.append(FieldChange(name, old, new, cleared=name in cleared and new is None))

    database_only = (
        [(name, stored.values[name]) for name in sorted(preserved) if stored.values[name] is not None]
        if stored
        else []
    )
    if database_only:
        issues.info(
            "DB_ONLY_VALUES",
            f"{row.slug}: stored values not stated in the CSV (kept): "
            + ", ".join(f"{name}={shorten(value)}" for name, value in database_only),
            **where,
        )

    return DestinationPlan(
        row=row,
        stored=stored,
        values=values,
        changes=changes,
        category_codes=new_codes,
        old_category_codes=old_codes,
        categories_changed=categories_changed,
        hours_removed=sorted(stored_hours - target),
        hours_added=sorted(target - stored_hours),
        hours_removal_reason=(
            None
            if not stored_hours - target
            else HOURS_REMOVED_STATUS_CHANGE
            if status in (OpeningHoursStatus.UNKNOWN, OpeningHoursStatus.ALWAYS_OPEN)
            else HOURS_REMOVED_REPLACED
        ),
        database_only=database_only,
        closures_removed=sorted(stored_closures - target_closures),
        closures_added=sorted(target_closures - stored_closures),
    )


# --------------------------------------------------------------------------- duplicates


def _haversine_metres(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    phi1, phi2 = math.radians(lat1), math.radians(lat2)
    d_phi, d_lambda = phi2 - phi1, math.radians(lon2 - lon1)
    a = math.sin(d_phi / 2) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(d_lambda / 2) ** 2
    return 2 * 6_371_000 * math.asin(math.sqrt(a))


@dataclass(frozen=True, slots=True)
class _Entry:
    slug: str
    name_key: str
    district: str
    latitude: float
    longitude: float
    line: int | None
    in_file: bool


def _duplicate_analysis(
    plans: list[DestinationPlan],
    stored: dict[str, StoredDestination],
    file_slugs: set[str],
    issues: Issues,
) -> None:
    """Warnings only; nothing is merged (§B8.5). Pairs involve at least one file row."""
    from app.core.text import fold

    entries = [
        _Entry(
            p.row.slug, fold(p.values["name"]), str(p.values["district"]),
            p.values["latitude"], p.values["longitude"], p.row.line, True,
        )
        for p in plans
    ] + [
        _Entry(
            s.slug, s.name_key, str(s.values["district"]),
            s.values["latitude"], s.values["longitude"], None, False,
        )
        for slug, s in sorted(stored.items())
        if slug not in file_slugs
    ]

    def report(code: str, first: _Entry, second: _Entry, message: str) -> None:
        anchor = first if first.in_file else second
        issues.warning(code, message, file=DESTINATIONS_FILE, line=anchor.line, column="name")

    by_district: dict[str, list[_Entry]] = defaultdict(list)
    for entry in entries:
        by_district[entry.district].append(entry)
    for group in by_district.values():
        for i, first in enumerate(group):
            for second in group[i + 1 :]:
                if not (first.in_file or second.in_file):
                    continue
                if first.name_key == second.name_key:
                    report(
                        "DUPLICATE_NAME", first, second,
                        f"{first.slug} and {second.slug} have the same name in the same district.",
                    )
                    continue
                matcher = difflib.SequenceMatcher(None, first.name_key, second.name_key)
                if (
                    matcher.real_quick_ratio() >= SIMILARITY_THRESHOLD
                    and matcher.quick_ratio() >= SIMILARITY_THRESHOLD
                    and matcher.ratio() >= SIMILARITY_THRESHOLD
                ):
                    report(
                        "SIMILAR_NAME", first, second,
                        f"{first.slug} and {second.slug} have similar names in the same district.",
                    )

    cell = 0.002  # degrees; ≥ 200 m in both axes across Kerala, so neighbours suffice
    grid: dict[tuple[int, int], list[_Entry]] = defaultdict(list)
    for entry in entries:
        grid[(math.floor(entry.latitude / cell), math.floor(entry.longitude / cell))].append(entry)
    seen: set[tuple[str, str]] = set()
    for (gx, gy), members in grid.items():
        neighbours = [
            other
            for dx in (-1, 0, 1)
            for dy in (-1, 0, 1)
            for other in grid.get((gx + dx, gy + dy), [])
        ]
        for first in members:
            for second in neighbours:
                pair = tuple(sorted((first.slug, second.slug)))
                if first.slug == second.slug or pair in seen:
                    continue
                if not (first.in_file or second.in_file):
                    continue
                seen.add(pair)  # type: ignore[arg-type]
                distance = _haversine_metres(
                    first.latitude, first.longitude, second.latitude, second.longitude
                )
                if distance < NEARBY_METRES:
                    report(
                        "NEARBY_DESTINATIONS", first, second,
                        f"{pair[0]} and {pair[1]} are {distance:.0f} m apart (possible duplicate "
                        "or renamed slug).",
                    )


# --------------------------------------------------------------------------- applying


def _apply(session: Session, plan: ImportPlan, now: datetime) -> None:
    for category_plan in plan.categories:
        row = category_plan.row
        values = {
            "name": row.name,
            "default_visit_minutes": row.default_visit_minutes,
            "display_order": row.display_order,
        }
        if category_plan.existing_id is None:
            session.execute(insert(Category).values(code=row.code, **values))
        elif category_plan.changes:
            session.execute(
                update(Category).where(Category.id == category_plan.existing_id).values(**values)
            )
    category_ids = {code: id_ for code, id_ in session.execute(select(Category.code, Category.id))}

    touched: set[str] = set()
    for destination_plan in plan.destinations:
        if destination_plan.action == "unchanged":
            continue
        touched.add(destination_plan.row.slug)
        values = destination_plan.values
        name_key, search_text = destination_keys(
            0,
            values["slug"],
            values["name"],
            values["short_description"],
            values["location_text"],
            values["description"],
        )
        primary_id = category_ids[destination_plan.category_codes[0]]
        if destination_plan.stored is None:
            destination_id = session.execute(
                insert(Destination)
                .values(
                    **values,
                    primary_category_id=primary_id,
                    name_key=name_key,
                    search_text=search_text,
                    created_at=now,
                    updated_at=now,
                )
                .returning(Destination.id)
            ).scalar_one()
        else:
            destination_id = destination_plan.stored.id
            session.execute(
                update(Destination)
                .where(Destination.id == destination_id)
                .values(
                    **{change.field: change.new for change in destination_plan.changes},
                    primary_category_id=primary_id,
                    name_key=name_key,
                    search_text=search_text,
                    updated_at=now,
                )
            )
        if destination_plan.categories_changed:
            session.execute(
                delete(destination_categories).where(
                    destination_categories.c.destination_id == destination_id
                )
            )
            session.execute(
                insert(destination_categories),
                [
                    {"destination_id": destination_id, "category_id": category_ids[code]}
                    for code in destination_plan.category_codes
                ],
            )
        for day, open_time, close_time in destination_plan.hours_removed:
            session.execute(
                delete(DestinationOpeningHours).where(
                    DestinationOpeningHours.destination_id == destination_id,
                    DestinationOpeningHours.day_of_week == day,
                    DestinationOpeningHours.open_time == open_time,
                    DestinationOpeningHours.close_time == close_time,
                )
            )
        if destination_plan.hours_added:
            session.execute(
                insert(DestinationOpeningHours),
                [
                    {
                        "destination_id": destination_id,
                        "day_of_week": day,
                        "open_time": open_time,
                        "close_time": close_time,
                    }
                    for day, open_time, close_time in destination_plan.hours_added
                ],
            )
        for day, evidence_ids in destination_plan.closures_removed:
            session.execute(
                delete(DestinationKnownClosure).where(
                    DestinationKnownClosure.destination_id == destination_id,
                    DestinationKnownClosure.day_of_week == day,
                    DestinationKnownClosure.evidence_ids == evidence_ids,
                )
            )
        if destination_plan.closures_added:
            session.execute(
                insert(DestinationKnownClosure),
                [
                    {"destination_id": destination_id, "day_of_week": day, "evidence_ids": evidence_ids}
                    for day, evidence_ids in destination_plan.closures_added
                ],
            )

    for missing in plan.missing:
        if missing.deactivate:
            session.execute(
                update(Destination)
                .where(Destination.id == missing.id)
                .values(is_active=False, updated_at=now)
            )

    # Derived keys are recomputed for every destination so stored keys always match the
    # application's fold (§B8.7 step 9). Refreshes do not change updated_at.
    for row in session.execute(
        select(
            Destination.id,
            Destination.slug,
            Destination.name,
            Destination.short_description,
            Destination.location_text,
            Destination.description,
            Destination.name_key,
            Destination.search_text,
        ).order_by(Destination.id)
    ):
        name_key, search_text = destination_keys(
            row.id, row.slug, row.name, row.short_description, row.location_text, row.description
        )
        if (name_key, search_text) != (row.name_key, row.search_text):
            session.execute(
                update(Destination)
                .where(Destination.id == row.id)
                .values(
                    name_key=name_key, search_text=search_text, updated_at=Destination.updated_at
                )
            )
            if row.slug not in touched:
                plan.derived_refreshed.append(row.slug)
    session.flush()


# --------------------------------------------------------------------------- report


def plan_lines(plan: ImportPlan) -> list[str]:
    """Human-readable change plan (every update, clear, link and hours change)."""
    lines: list[str] = []
    for category_plan in plan.categories:
        if category_plan.action == "create":
            lines.append(f"CREATE category {category_plan.row.code}")
        for change in category_plan.changes:
            lines.append(
                f"UPDATE category {category_plan.row.code} {change.field}: "
                f"{shorten(change.old)} -> {shorten(change.new)}"
            )
    for destination_plan in plan.destinations:
        slug = destination_plan.row.slug
        if destination_plan.action == "create":
            lines.append(f"CREATE {slug} (line {destination_plan.row.line})")
        for change in destination_plan.changes if destination_plan.stored else []:
            verb = "CLEAR" if change.cleared else "UPDATE"
            lines.append(
                f"{verb} {slug} {change.field}: {shorten(change.old)} -> {shorten(change.new)}"
            )
        if destination_plan.stored and destination_plan.categories_changed:
            lines.append(
                f"UPDATE {slug} category_codes: {'|'.join(destination_plan.old_category_codes or [])}"
                f" -> {'|'.join(destination_plan.category_codes)}"
            )
        status = destination_plan.values["opening_hours_status"]
        reason = (
            f"status changed to {status.value}"
            if destination_plan.hours_removal_reason == HOURS_REMOVED_STATUS_CHANGE
            else f"replaced by {HOURS_FILE}"
        )
        for day, open_time, close_time in destination_plan.hours_removed:
            lines.append(
                f"REMOVE HOURS {slug} day {day} {open_time:%H:%M}-{close_time:%H:%M} ({reason})"
            )
        for day, open_time, close_time in destination_plan.hours_added:
            lines.append(f"ADD HOURS {slug} day {day} {open_time:%H:%M}-{close_time:%H:%M}")
        for day, evidence_ids in destination_plan.closures_removed:
            lines.append(f"REMOVE KNOWN CLOSURE {slug} day {day} ({evidence_ids})")
        for day, evidence_ids in destination_plan.closures_added:
            lines.append(f"ADD KNOWN CLOSURE {slug} day {day} ({evidence_ids})")
    for missing in plan.missing:
        if missing.deactivate:
            lines.append(f"DEACTIVATE {missing.slug} (missing from {DESTINATIONS_FILE})")
    for slug in plan.derived_refreshed:
        lines.append(f"DERIVED_REFRESHED {slug} (name_key/search_text recomputed)")
    return lines


def result_as_dict(result: ImportResult) -> dict[str, Any]:
    plan = result.plan
    return {
        "dry_run": result.dry_run,
        "outcome": result.outcome,
        "exit_code": result.exit_code,
        "files": [{"name": f.name, "sha256": f.sha256} for f in result.files],
        "summary": result.summary,
        "issues": [issue.as_dict() for issue in result.issues.items],
        "plan": None
        if plan is None
        else {
            "lines": plan_lines(plan),
            "categories": [
                {
                    "code": c.row.code,
                    "action": c.action,
                    "changes": [change.as_dict() for change in c.changes],
                }
                for c in plan.categories
            ],
            "destinations": [
                {
                    "slug": d.row.slug,
                    "line": d.row.line,
                    "action": d.action,
                    "changes": [change.as_dict() for change in d.changes],
                    "category_codes": d.category_codes,
                    "previous_category_codes": d.old_category_codes,
                    "opening_hours_removed": [_period(p) for p in d.hours_removed],
                    "opening_hours_removal_reason": d.hours_removal_reason,
                    "opening_hours_added": [_period(p) for p in d.hours_added],
                    "known_closures_removed": [_closure(c) for c in d.closures_removed],
                    "known_closures_added": [_closure(c) for c in d.closures_added],
                    "database_only": [
                        {"field": name, "value": shorten(value)} for name, value in d.database_only
                    ],
                }
                for d in plan.destinations
            ],
            "missing_from_csv": [
                {"slug": m.slug, "is_active": m.is_active, "deactivate": m.deactivate}
                for m in plan.missing
            ],
            "categories_missing_from_csv": plan.missing_categories,
            "derived_refreshed": plan.derived_refreshed,
        },
    }


def _period(period: HoursPeriod) -> dict[str, Any]:
    day, open_time, close_time = period
    return {"day_of_week": day, "open_time": f"{open_time:%H:%M}", "close_time": f"{close_time:%H:%M}"}


def _closure(closure: Closure) -> dict[str, Any]:
    day, evidence_ids = closure
    return {"day_of_week": day, "evidence_ids": evidence_ids.split("|")}
