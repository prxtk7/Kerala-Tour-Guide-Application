r"""Import the destination catalogue from CSV files (TECHNICAL_DESIGN §B8).

Usage (from ``backend/``)::

    .venv\Scripts\python -m app.cli.import_catalogue --data-dir data [--dry-run] [--strict]
        [--deactivate-missing] [--report PATH]

Reads ``categories.csv``, ``destinations.csv`` and ``destination_opening_hours.csv``
from ``--data-dir``. The import is a patch, not a snapshot: an empty cell keeps the stored
value, ``__CLEAR__`` clears an optional value, and destinations missing from the file are
reported and left unchanged unless ``--deactivate-missing`` is given. Nothing is written
when any error is found (or any warning with ``--strict``); ``--dry-run`` applies the plan
in a transaction and rolls it back.

Exit codes: 0 success, 1 validation failure, 2 database failure, 3 usage error.
Needs database settings only (no application secrets). Run one import at a time.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import NoReturn, TextIO

from app.core.config import ConfigurationError, load_database_settings
from app.db.session import create_db_engine, create_session_factory
from app.services.catalogue_import import (
    EXIT_USAGE,
    ImportResult,
    plan_lines,
    result_as_dict,
    run_import,
)


class _Parser(argparse.ArgumentParser):
    def error(self, message: str) -> NoReturn:
        self.print_usage(sys.stderr)
        print(f"{self.prog}: error: {message}", file=sys.stderr)
        raise SystemExit(EXIT_USAGE)


def build_parser() -> argparse.ArgumentParser:
    parser = _Parser(
        prog="python -m app.cli.import_catalogue",
        description="Validate and import the destination catalogue CSV files.",
    )
    parser.add_argument("--data-dir", required=True, type=Path, help="Directory with the CSV files.")
    parser.add_argument("--dry-run", action="store_true", help="Apply, report and roll back.")
    parser.add_argument(
        "--strict",
        action="store_true",
        help="Treat warnings as errors. Destinations missing from destinations.csv are "
        "warnings, so --strict rejects any import that --deactivate-missing would act on.",
    )
    parser.add_argument(
        "--deactivate-missing",
        action="store_true",
        help="Deactivate destinations that are in the database but not in destinations.csv.",
    )
    parser.add_argument("--report", type=Path, help="Also write the report and plan as JSON.")
    return parser


def print_report(result: ImportResult, out: TextIO) -> None:
    title = "Catalogue import" + (" (dry run)" if result.dry_run else "")
    print(title, file=out)
    for file in result.files:
        print(f"  {file.name}  sha256={file.sha256 or '-'}", file=out)
    for issue in result.issues.items:
        where = ":".join(str(part) for part in (issue.file, issue.line) if part is not None)
        column = f" [{issue.column}]" if issue.column else ""
        print(f"{issue.severity.upper():7} {issue.code} {where}{column} - {issue.message}", file=out)
    if result.plan is not None and result.outcome in ("applied", "dry_run"):
        lines = plan_lines(result.plan)
        print(f"Plan ({len(lines)} change(s)):", file=out)
        for line in lines:
            print(f"  {line}", file=out)
    summary = result.summary
    print(
        "Summary: "
        f"categories inserted {summary['categories_inserted']}, "
        f"updated {summary['categories_updated']}; "
        f"destinations inserted {summary['destinations_inserted']}, "
        f"updated {summary['destinations_updated']}, "
        f"unchanged {summary['destinations_unchanged']}, "
        f"deactivated {summary['destinations_deactivated']}; "
        f"fields cleared {summary['fields_cleared']}; "
        f"opening-hours rows removed {summary['opening_hours_rows_removed']} "
        f"(status change {summary['opening_hours_rows_removed_by_status_change']}, "
        f"replaced by hours file {summary['opening_hours_rows_replaced_by_hours_file']}); "
        f"derived keys refreshed {summary['derived_keys_refreshed']}; "
        f"errors {summary['errors']}; warnings {summary['warnings']}.",
        file=out,
    )
    outcome = {
        "applied": "Committed.",
        "dry_run": "Dry run: all changes rolled back; nothing was written.",
        "rejected": "Rejected: nothing was written.",
        "database_error": "Database failure: rolled back; nothing was written.",
    }[result.outcome]
    print(outcome, file=out)


def main(argv: list[str] | None = None) -> int:
    # Messages may contain non-Latin text; never fail on a narrow console encoding.
    for stream in (sys.stdout, sys.stderr):
        reconfigure = getattr(stream, "reconfigure", None)
        if reconfigure is not None:
            reconfigure(errors="backslashreplace")
    args = build_parser().parse_args(argv)
    if not args.data_dir.is_dir():
        print(f"error: --data-dir {args.data_dir} is not a directory", file=sys.stderr)
        return EXIT_USAGE
    try:
        settings = load_database_settings()
    except ConfigurationError as exc:
        print(exc, file=sys.stderr)
        return EXIT_USAGE
    engine = create_db_engine(settings.database_url)
    try:
        result = run_import(
            create_session_factory(engine),
            args.data_dir,
            dry_run=args.dry_run,
            strict=args.strict,
            deactivate_missing=args.deactivate_missing,
        )
    finally:
        engine.dispose()
    print_report(result, sys.stdout)
    if args.report is not None:
        args.report.write_text(
            json.dumps(result_as_dict(result), ensure_ascii=False, indent=2), encoding="utf-8"
        )
    return result.exit_code


if __name__ == "__main__":
    raise SystemExit(main())
