"""Catalogue CSV files: reading, cell normalisation and per-cell parsing
(TECHNICAL_DESIGN §B6, §B8.1–§B8.3).

This module knows nothing about the database. It turns the three source files into
typed rows plus a list of issues; ``app.services.catalogue_import`` merges those rows
with the stored catalogue, plans and applies the changes.
"""

from __future__ import annotations

import csv
import hashlib
import io
import re
import unicodedata
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import date, time
from decimal import Decimal, InvalidOperation
from enum import Enum
from pathlib import Path
from typing import Any
from urllib.parse import urlsplit

from app.core.text import NAME_KEY_MAX_LENGTH, fold
from app.db.models.enums import EntryFeeStatus, OpeningHoursStatus
from app.reference import District

# --------------------------------------------------------------------------- files

CATEGORIES_FILE = "categories.csv"
DESTINATIONS_FILE = "destinations.csv"
HOURS_FILE = "destination_opening_hours.csv"

MAX_FILE_BYTES = 5 * 1024 * 1024
MAX_DATA_ROWS = 5000

CLEAR_TOKEN = "__CLEAR__"

CATEGORY_COLUMNS = ("code", "name", "default_visit_minutes", "display_order")
DESTINATION_COLUMNS = (
    "slug",
    "name",
    "district",
    "category_codes",
    "latitude",
    "longitude",
    "location_text",
    "short_description",
    "description",
    "typical_visit_minutes",
    "opening_hours_status",
    "entry_fee_status",
    "entry_fee_domestic_adult_inr",
    "entry_fee_foreign_adult_inr",
    "notes",
    "website_url",
    "image_ref",
    "image_attribution",
    "image_licence",
    "image_alt_text",
    "image_source_url",
    "source_name",
    "source_url",
    "source_retrieved_on",
    "last_verified_on",
    "is_active",
)
HOURS_COLUMNS = ("destination_slug", "day_of_week", "open_time", "close_time")

# Planner 1.2: known weekly closures. Optional file: when it is absent, stored closures are
# kept unchanged. Evidence IDs refer to the curation evidence log.
KNOWN_CLOSURES_FILE = "destination_known_closures.csv"
KNOWN_CLOSURES_COLUMNS = ("destination_slug", "day_of_week", "evidence_ids")
EVIDENCE_LOG_PATH = ("curation", "evidence_log.csv")
EVIDENCE_LOG_COLUMNS = ("evidence_id", "destination_slug", "field_name", "evidence_role", "source_type")
EVIDENCE_ID_PATTERN = re.compile(r"EV-[0-9]{4,}")
MAX_EVIDENCE_IDS = 10
# Evidence for a closure must be an external source recorded for the closure or the opening
# hours of the same destination. Curator assessments, leads (search results not yet read as
# sources), derived and comparison rows are not accepted; at least one cited row must be
# PRIMARY. A CONFLICT row is a source that disagrees on some detail (for example the times)
# and may still state the closure day.
CLOSURE_EVIDENCE_FIELDS = frozenset({"closures", "opening_hours"})
CLOSURE_EVIDENCE_ROLES = frozenset({"PRIMARY", "CROSS_CHECK", "CONFLICT"})
CLOSURE_REQUIRED_ROLE = "PRIMARY"
NON_EXTERNAL_SOURCE_TYPES = frozenset({"CURATOR_ASSESSMENT"})

MULTILINE_COLUMNS = frozenset({"description", "notes"})

# Zero-width and bidirectional formatting characters (rejected everywhere).
FORBIDDEN_FORMAT_CHARACTERS = frozenset(
    "​‌‍⁠⁡⁢⁣⁤﻿"  # zero-width
    "‎‏؜‪‫‬‭‮⁦⁧⁨⁩"  # bidi
    "  "  # line/paragraph separators
)

# Legacy Malayalam chillu spelling (TECHNICAL_DESIGN §B8.1): before Unicode 5.1 a chillu
# was written <consonant, VIRAMA U+0D4D, ZWJ U+200D>. The atomic chillus U+0D7A–U+0D7F have
# no canonical equivalence to these sequences, and fold() treats ZWJ as a separator, so the
# importer rewrites exactly these six sequences to their atomic letters before validation.
LEGACY_CHILLU_TO_ATOMIC = {
    "ണ്‍": "ൺ",  # NNA -> chillu NN
    "ന്‍": "ൻ",  # NA  -> chillu N
    "ര്‍": "ർ",  # RA  -> chillu RR
    "ല്‍": "ൽ",  # LA  -> chillu L
    "ള്‍": "ൾ",  # LLA -> chillu LL
    "ക്‍": "ൿ",  # KA  -> chillu K
}
_LEGACY_CHILLU = re.compile("|".join(LEGACY_CHILLU_TO_ATOMIC))

# Every other ZWNJ/ZWJ stays rejected: fold() treats them as separators, so a word-internal
# joiner would split one word into two search terms and two name keys.
JOINER_CHARACTERS = frozenset("‌‍")
JOINER_HINT = (
    " Zero-width joiners are accepted only in the six legacy Malayalam chillu sequences "
    "(ണ, ന, ര, ല, ള or ക + virama + U+200D), which are stored as atomic chillus "
    "(U+0D7A–U+0D7F); remove every other U+200C/U+200D."
)


def canonicalise_legacy_chillus(value: str) -> str:
    """Rewrite the six legacy chillu sequences to atomic chillus; nothing else changes."""
    return _LEGACY_CHILLU.sub(lambda match: LEGACY_CHILLU_TO_ATOMIC[match.group()], value)

# --------------------------------------------------------------------------- issues

ERROR = "error"
WARNING = "warning"
INFO = "info"
REPORT_VALUE_LENGTH = 80


def shorten(value: object) -> str:
    """Report form of a value: ``null`` for None, at most 80 characters."""
    if value is None:
        return "null"
    if isinstance(value, bool):
        text = "true" if value else "false"
    elif isinstance(value, time):
        text = value.strftime("%H:%M")
    elif isinstance(value, Enum):
        text = str(value.value)
    else:
        text = str(value)
    text = text.replace("\n", "\\n")
    return text if len(text) <= REPORT_VALUE_LENGTH else text[: REPORT_VALUE_LENGTH - 1] + "…"


@dataclass(frozen=True, slots=True)
class Issue:
    severity: str
    code: str
    message: str
    file: str | None = None
    line: int | None = None
    column: str | None = None

    def as_dict(self) -> dict[str, Any]:
        return {
            "severity": self.severity,
            "code": self.code,
            "file": self.file,
            "line": self.line,
            "column": self.column,
            "message": self.message,
        }


@dataclass
class Issues:
    items: list[Issue] = field(default_factory=list)

    def add(
        self,
        severity: str,
        code: str,
        message: str,
        file: str | None = None,
        line: int | None = None,
        column: str | None = None,
    ) -> None:
        self.items.append(Issue(severity, code, message, file, line, column))

    def error(self, code: str, message: str, **where: Any) -> None:
        self.add(ERROR, code, message, **where)

    def warning(self, code: str, message: str, **where: Any) -> None:
        self.add(WARNING, code, message, **where)

    def info(self, code: str, message: str, **where: Any) -> None:
        self.add(INFO, code, message, **where)

    def count(self, severity: str) -> int:
        return sum(1 for item in self.items if item.severity == severity)

    @property
    def errors(self) -> int:
        return self.count(ERROR)

    @property
    def warnings(self) -> int:
        return self.count(WARNING)

    def codes(self, severity: str | None = None) -> list[str]:
        return [i.code for i in self.items if severity is None or i.severity == severity]


# --------------------------------------------------------------------------- reading


@dataclass(frozen=True, slots=True)
class RawRow:
    line: int
    cells: dict[str, str]


@dataclass
class CsvFile:
    name: str
    sha256: str | None
    rows: list[RawRow]
    readable: bool


def _clean_cell(value: str, column: str, file: str, line: int, issues: Issues) -> str:
    value = value.replace("\r\n", "\n").replace("\r", "\n").strip()
    value = unicodedata.normalize("NFC", value)
    # Before the invisible-character check, so the joiner of a legacy chillu is never seen.
    canonical = canonicalise_legacy_chillus(value)
    if canonical != value:
        issues.info(
            "LEGACY_CHILLU_CANONICALISED",
            "Legacy Malayalam chillu sequences (consonant + virama + U+200D) were stored "
            "as atomic chillu letters (U+0D7A–U+0D7F).",
            file=file, line=line, column=column,
        )
        value = canonical
    for char in value:
        if char == "\n":
            if column not in MULTILINE_COLUMNS:
                issues.error(
                    "NEWLINE_NOT_ALLOWED",
                    "Line breaks are allowed only in description and notes.",
                    file=file, line=line, column=column,
                )
                break
        elif unicodedata.category(char) == "Cc" or char in FORBIDDEN_FORMAT_CHARACTERS:
            message = f"Control, zero-width or bidirectional formatting character U+{ord(char):04X}."
            if char in JOINER_CHARACTERS:
                message += JOINER_HINT
            issues.error("FORBIDDEN_CHARACTER", message, file=file, line=line, column=column)
            break
    return value


def read_csv(path: Path, columns: tuple[str, ...], issues: Issues) -> CsvFile:
    """Read one file completely (§B8.1). Problems are recorded in ``issues``."""
    name = path.name
    if not path.is_file():
        issues.error("FILE_MISSING", f"Required file {name} was not found.", file=name)
        return CsvFile(name, None, [], False)
    data = path.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    if len(data) > MAX_FILE_BYTES:
        issues.error("FILE_TOO_LARGE", f"File exceeds {MAX_FILE_BYTES} bytes.", file=name)
        return CsvFile(name, digest, [], False)
    if data.startswith(b"\xef\xbb\xbf"):
        data = data[3:]
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError as exc:
        line = data[: exc.start].count(b"\n") + 1
        issues.error("INVALID_UTF8", "File is not valid UTF-8.", file=name, line=line)
        return CsvFile(name, digest, [], False)

    reader = csv.reader(io.StringIO(text, newline=""), strict=True)
    rows: list[RawRow] = []
    header: list[str] | None = None
    previous_end = 0
    try:
        for record in reader:
            start = previous_end + 1
            previous_end = reader.line_num
            if not record:  # a completely empty line carries no row
                continue
            if header is None:
                header = [cell.strip().lstrip("﻿") for cell in record]
                if not _check_header(header, columns, name, issues):
                    return CsvFile(name, digest, [], False)
                continue
            if len(rows) >= MAX_DATA_ROWS:
                issues.error(
                    "TOO_MANY_ROWS", f"More than {MAX_DATA_ROWS} data rows.", file=name, line=start
                )
                return CsvFile(name, digest, rows, False)
            if len(record) != len(header):
                issues.error(
                    "FIELD_COUNT",
                    f"Expected {len(header)} fields, found {len(record)}.",
                    file=name, line=start,
                )
                continue
            cells = {
                column: _clean_cell(value, column, name, start, issues)
                for column, value in zip(header, record, strict=True)
            }
            rows.append(RawRow(start, cells))
    except csv.Error as exc:
        issues.error("MALFORMED_CSV", f"Malformed CSV: {exc}.", file=name, line=reader.line_num)
        return CsvFile(name, digest, rows, False)
    if header is None:
        issues.error("MISSING_HEADER", "File has no header row.", file=name)
        return CsvFile(name, digest, [], False)
    return CsvFile(name, digest, rows, True)


def _check_header(header: list[str], expected: tuple[str, ...], file: str, issues: Issues) -> bool:
    ok = True
    seen: set[str] = set()
    for column in header:
        if column in seen:
            issues.error("DUPLICATE_COLUMN", f"Column {column!r} appears twice.", file=file, line=1)
            ok = False
        seen.add(column)
        if column not in expected:
            issues.error(
                "UNKNOWN_COLUMN", f"Unknown column {shorten(column)!r}.", file=file, line=1
            )
            ok = False
    for column in expected:
        if column not in seen:
            issues.error("MISSING_COLUMN", f"Missing column {column!r}.", file=file, line=1)
            ok = False
    return ok


# --------------------------------------------------------------------------- cell parsing


class CellError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code
        self.message = message


_INTEGER = re.compile(r"-?[0-9]+")
_COORDINATE = re.compile(r"-?[0-9]+(\.[0-9]{1,6})?")
_DATE = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}")
_TIME = re.compile(r"([01][0-9]|2[0-3]):[0-5][0-9]")
SLUG_PATTERN = re.compile(r"[a-z0-9]+(-[a-z0-9]+)*")
CATEGORY_CODE_PATTERN = re.compile(r"[A-Z][A-Z_]*")
IMAGE_REF_PATTERN = re.compile(r"([a-z0-9_-]+/)*[a-z0-9_-]+\.(jpg|jpeg|png|webp)")

IMAGE_LICENCES = ("CC0", "PUBLIC_DOMAIN", "CC-BY-4.0", "CC-BY-SA-4.0", "OWN")

# Kerala bounding box (sanity check, §B6).
LATITUDE_RANGE = (8.0, 13.0)
LONGITUDE_RANGE = (74.5, 77.6)


def parse_text(value: str, max_length: int) -> str:
    if len(value) > max_length:
        raise CellError("TOO_LONG", f"At most {max_length} characters.")
    return value


def parse_int(value: str, low: int, high: int | None = None) -> int:
    if not _INTEGER.fullmatch(value):
        raise CellError("INVALID_INTEGER", "Must be a whole number without a decimal part.")
    number = int(value)
    if number < low or (high is not None and number > high):
        bound = f"{low}–{high}" if high is not None else f"≥ {low}"
        raise CellError("OUT_OF_RANGE", f"Must be {bound}.")
    return number


def parse_coordinate(value: str, low: float, high: float) -> float:
    if not _COORDINATE.fullmatch(value):
        raise CellError(
            "INVALID_COORDINATE", "Must be a decimal number with at most 6 decimal places."
        )
    try:
        number = Decimal(value)
    except InvalidOperation:  # pragma: no cover - excluded by the pattern
        raise CellError("INVALID_COORDINATE", "Not a number.") from None
    if not Decimal(str(low)) <= number <= Decimal(str(high)):
        raise CellError("OUTSIDE_KERALA", f"Must be within {low}–{high} (Kerala bounding box).")
    return float(number)


def parse_bool(value: str) -> bool:
    if value == "true":
        return True
    if value == "false":
        return False
    raise CellError("INVALID_BOOLEAN", "Must be true or false.")


def parse_date(value: str, today: date) -> date:
    if not _DATE.fullmatch(value):
        raise CellError("INVALID_DATE", "Must be a date YYYY-MM-DD.")
    try:
        parsed = date.fromisoformat(value)
    except ValueError:
        raise CellError("INVALID_DATE", "Not a calendar date.") from None
    if parsed > today:
        raise CellError("DATE_IN_FUTURE", "Must not be in the future.")
    return parsed


def parse_time(value: str) -> time:
    if not _TIME.fullmatch(value):
        raise CellError("INVALID_TIME", "Must be a time HH:MM (00:00–23:59).")
    return time(int(value[:2]), int(value[3:]))


def parse_enum(value: str, choices: tuple[str, ...]) -> str:
    if value not in choices:
        raise CellError("INVALID_VALUE", f"Must be one of {', '.join(choices)}.")
    return value


_GOOGLE_SUFFIXES = (
    "goo.gl",
    "g.co",
    "googleusercontent.com",
    "ggpht.com",
    "gstatic.com",
    "googleapis.com",
)


def is_google_host(host: str) -> bool:
    """``google.<tld>`` and its subdomains, plus Google's link and content hosts (§B6)."""
    host = host.lower().rstrip(".")
    if any(host == suffix or host.endswith("." + suffix) for suffix in _GOOGLE_SUFFIXES):
        return True
    labels = host.split(".")
    for index, label in enumerate(labels):
        if label == "google":
            tld = labels[index + 1 :]
            if 1 <= len(tld) <= 2 and all(part.isalpha() and 2 <= len(part) <= 3 for part in tld):
                return True
    return False


def names_google(value: str) -> bool:
    return "google" in fold(value).replace(" ", "")


def parse_https_url(value: str, *, reject_google: bool) -> str:
    if len(value) > 500:
        raise CellError("TOO_LONG", "At most 500 characters.")
    if any(char.isspace() for char in value):
        raise CellError("INVALID_URL", "A URL must not contain whitespace.")
    try:
        parts = urlsplit(value)
        host = parts.hostname
        parts.port  # noqa: B018 - raises ValueError for an invalid port
    except ValueError:
        raise CellError("INVALID_URL", "Not a valid URL.") from None
    if parts.scheme != "https" or not host:
        raise CellError("URL_NOT_HTTPS", "Must be an https:// URL with a host.")
    if parts.username is not None or parts.password is not None:
        raise CellError("INVALID_URL", "A URL must not contain credentials.")
    if reject_google and is_google_host(host):
        raise CellError("GOOGLE_URL", "Google and Google Maps URLs are not accepted (§B8.6).")
    return value


def parse_image_ref(value: str) -> str:
    if len(value) > 500:
        raise CellError("TOO_LONG", "At most 500 characters.")
    if "://" in value or value.startswith("//") or ":" in value.split("/", 1)[0]:
        raise CellError(
            "IMAGE_REF_NOT_RELATIVE",
            "image_ref must be a relative path into application image storage, not a URL.",
        )
    if not is_valid_image_ref(value):
        raise CellError(
            "INVALID_IMAGE_REF",
            "Lower-case path segments of a-z, 0-9, '_' and '-' separated by '/', ending in "
            ".jpg, .jpeg, .png or .webp.",
        )
    return value


def is_valid_image_ref(value: str) -> bool:
    """True for a relative path that stays inside the image storage namespace.

    The allow-list admits only lower-case ``[a-z0-9_-]`` segments separated by single
    ``/`` and a final ``.jpg|.jpeg|.png|.webp`` extension, so a value can never contain
    a scheme, host, leading ``/``, ``.``/``..`` segment, backslash, ``%``-escape, query
    or fragment. Used by the importer and again when building image URLs.
    """
    return len(value) <= 500 and IMAGE_REF_PATTERN.fullmatch(value) is not None


def contains_reserved_token(value: str) -> bool:
    return CLEAR_TOKEN.lower() in value.lower()


# --------------------------------------------------------------------------- column specs


class ColumnClass(Enum):
    REQUIRED = "required"
    OPTIONAL = "optional"
    REQUIRED_ON_CREATE = "required_on_create"
    DEFAULTED = "defaulted"


class Kind(Enum):
    EMPTY = "empty"
    CLEAR = "clear"
    VALUE = "value"


@dataclass(frozen=True, slots=True)
class Cell:
    kind: Kind
    value: Any = None


EMPTY = Cell(Kind.EMPTY)
CLEAR = Cell(Kind.CLEAR)


def _parse_name(value: str) -> str:
    parse_text(value, 150)
    key = fold(value)
    if not key:
        raise CellError("NAME_FOLDS_EMPTY", "The name contains no letters or digits.")
    if len(key) > NAME_KEY_MAX_LENGTH:
        raise CellError(
            "NAME_KEY_TOO_LONG",
            f"The folded name exceeds {NAME_KEY_MAX_LENGTH} characters (compatibility "
            "characters such as ligatures expand when folded).",
        )
    return value


def _parse_slug(value: str) -> str:
    if len(value) > 100 or not SLUG_PATTERN.fullmatch(value):
        raise CellError(
            "INVALID_SLUG", "Lower-case letters and digits separated by single hyphens; ≤ 100."
        )
    return value


def _parse_source_name(value: str) -> str:
    parse_text(value, 200)
    if names_google(value):
        raise CellError("GOOGLE_SOURCE", "source_name must not name Google or Google Maps (§B8.6).")
    return value


def _parse_category_codes(value: str) -> list[str]:
    codes = [part.strip() for part in value.split("|")]
    if any(not code for code in codes):
        raise CellError("INVALID_CATEGORY_CODES", "Empty category code in the list.")
    if len(codes) > 5:
        raise CellError("INVALID_CATEGORY_CODES", "At most 5 category codes.")
    if len(set(codes)) != len(codes):
        raise CellError("INVALID_CATEGORY_CODES", "Category codes must be distinct.")
    return codes


@dataclass(frozen=True, slots=True)
class ColumnSpec:
    column_class: ColumnClass
    parse: Callable[[str, date], Any]


def _spec(column_class: ColumnClass, parse: Callable[[str], Any]) -> ColumnSpec:
    return ColumnSpec(column_class, lambda value, _today: parse(value))


R, O = ColumnClass.REQUIRED, ColumnClass.OPTIONAL
DESTINATION_SPECS: dict[str, ColumnSpec] = {
    "slug": _spec(R, _parse_slug),
    "name": _spec(R, _parse_name),
    "district": _spec(R, lambda v: District(parse_enum(v, tuple(District)))),
    "category_codes": _spec(R, _parse_category_codes),
    "latitude": _spec(R, lambda v: parse_coordinate(v, *LATITUDE_RANGE)),
    "longitude": _spec(R, lambda v: parse_coordinate(v, *LONGITUDE_RANGE)),
    "location_text": _spec(O, lambda v: parse_text(v, 200)),
    "short_description": _spec(R, lambda v: parse_text(v, 300)),
    "description": _spec(O, lambda v: parse_text(v, 5000)),
    "typical_visit_minutes": _spec(O, lambda v: parse_int(v, 10, 600)),
    "opening_hours_status": _spec(
        R, lambda v: OpeningHoursStatus(parse_enum(v, tuple(OpeningHoursStatus)))
    ),
    "entry_fee_status": _spec(R, lambda v: EntryFeeStatus(parse_enum(v, tuple(EntryFeeStatus)))),
    "entry_fee_domestic_adult_inr": _spec(O, lambda v: parse_int(v, 0)),
    "entry_fee_foreign_adult_inr": _spec(O, lambda v: parse_int(v, 0)),
    "notes": _spec(O, lambda v: parse_text(v, 2000)),
    "website_url": _spec(O, lambda v: parse_https_url(v, reject_google=False)),
    "image_ref": _spec(O, parse_image_ref),
    "image_attribution": _spec(O, lambda v: parse_text(v, 300)),
    "image_licence": _spec(O, lambda v: parse_enum(v, IMAGE_LICENCES)),
    "image_alt_text": _spec(O, lambda v: parse_text(v, 200)),
    "image_source_url": _spec(O, lambda v: parse_https_url(v, reject_google=True)),
    "source_name": _spec(R, _parse_source_name),
    "source_url": _spec(O, lambda v: parse_https_url(v, reject_google=True)),
    "source_retrieved_on": ColumnSpec(ColumnClass.REQUIRED_ON_CREATE, parse_date),
    "last_verified_on": ColumnSpec(O, parse_date),
    "is_active": _spec(ColumnClass.DEFAULTED, parse_bool),
}
assert tuple(DESTINATION_SPECS) == DESTINATION_COLUMNS

IMAGE_GROUP = ("image_ref", "image_attribution", "image_licence", "image_alt_text", "image_source_url")
FEE_AMOUNTS = ("entry_fee_domestic_adult_inr", "entry_fee_foreign_adult_inr")
# Columns stored 1:1 as Destination attributes (everything except category_codes).
DESTINATION_ATTRIBUTES = tuple(c for c in DESTINATION_COLUMNS if c != "category_codes")


# --------------------------------------------------------------------------- typed rows


@dataclass(frozen=True, slots=True)
class CategoryRow:
    line: int
    code: str
    name: str
    default_visit_minutes: int
    display_order: int


@dataclass(frozen=True, slots=True)
class DestinationRow:
    line: int
    slug: str
    cells: dict[str, Cell]  # every column except category_codes
    category_codes: list[str] | None


@dataclass(frozen=True, slots=True)
class HoursRow:
    line: int
    slug: str
    day_of_week: int
    open_time: time
    close_time: time


def _reject_reserved(row: RawRow, file: str, issues: Issues) -> bool:
    clean = True
    for column, value in row.cells.items():
        if contains_reserved_token(value):
            issues.error(
                "RESERVED_TOKEN",
                f"The reserved token {CLEAR_TOKEN} is not allowed here.",
                file=file, line=row.line, column=column,
            )
            clean = False
    return clean


def parse_category_rows(file: CsvFile, issues: Issues) -> list[CategoryRow]:
    parsed: list[CategoryRow] = []
    for row in file.rows:
        if not _reject_reserved(row, file.name, issues):
            continue
        values: dict[str, Any] = {}
        for column, parser in (
            ("code", _parse_category_code),
            ("name", lambda v: parse_text(v, 50)),
            ("default_visit_minutes", lambda v: parse_int(v, 15, 480)),
            ("display_order", lambda v: parse_int(v, 0)),
        ):
            value = row.cells[column]
            if value == "":
                issues.error("REQUIRED", "A value is required.", file=file.name, line=row.line, column=column)
                continue
            try:
                values[column] = parser(value)
            except CellError as exc:
                issues.error(exc.code, exc.message, file=file.name, line=row.line, column=column)
        if len(values) == 4:
            parsed.append(CategoryRow(row.line, **values))
    return parsed


def _parse_category_code(value: str) -> str:
    if len(value) > 30 or not CATEGORY_CODE_PATTERN.fullmatch(value):
        raise CellError("INVALID_CATEGORY_CODE", "Upper-case letters and underscores; ≤ 30.")
    return value


def parse_destination_rows(file: CsvFile, today: date, issues: Issues) -> list[DestinationRow]:
    """Per-cell validation (§B8.2, §B8.3). Rows with any error are still returned when the
    slug parsed, so later stages can report further problems; the import stops anyway."""
    parsed: list[DestinationRow] = []
    for row in file.rows:
        cells: dict[str, Cell] = {}
        codes: list[str] | None = None
        for column, spec in DESTINATION_SPECS.items():
            raw = row.cells[column]
            where = {"file": file.name, "line": row.line, "column": column}
            if raw == "":
                if spec.column_class is ColumnClass.REQUIRED:
                    issues.error("REQUIRED", "A value is required.", **where)
                cell = EMPTY
            elif raw == CLEAR_TOKEN and spec.column_class is ColumnClass.OPTIONAL:
                cell = CLEAR
            elif raw == CLEAR_TOKEN and spec.column_class in (
                ColumnClass.REQUIRED_ON_CREATE,
                ColumnClass.DEFAULTED,
            ):
                issues.error(
                    "CLEAR_NOT_ALLOWED", f"{column} cannot be cleared with {CLEAR_TOKEN}.", **where
                )
                cell = EMPTY
            elif contains_reserved_token(raw):
                issues.error(
                    "RESERVED_TOKEN",
                    f"The reserved token {CLEAR_TOKEN} is not allowed here "
                    "(only as the entire cell of an optional column).",
                    **where,
                )
                cell = EMPTY
            else:
                try:
                    cell = Cell(Kind.VALUE, spec.parse(raw, today))
                except CellError as exc:
                    issues.error(exc.code, exc.message, **where)
                    cell = EMPTY
            if column == "category_codes":
                codes = cell.value if cell.kind is Kind.VALUE else None
            else:
                cells[column] = cell
        slug_cell = cells["slug"]
        if slug_cell.kind is Kind.VALUE:
            parsed.append(DestinationRow(row.line, slug_cell.value, cells, codes))
    return parsed


def parse_hours_rows(file: CsvFile, issues: Issues) -> list[HoursRow]:
    parsed: list[HoursRow] = []
    for row in file.rows:
        if not _reject_reserved(row, file.name, issues):
            continue
        values: dict[str, Any] = {}
        for column, parser in (
            ("destination_slug", _parse_slug),
            ("day_of_week", lambda v: parse_int(v, 1, 7)),
            ("open_time", parse_time),
            ("close_time", parse_time),
        ):
            value = row.cells[column]
            if value == "":
                issues.error("REQUIRED", "A value is required.", file=file.name, line=row.line, column=column)
                continue
            try:
                values[column] = parser(value)
            except CellError as exc:
                issues.error(exc.code, exc.message, file=file.name, line=row.line, column=column)
        if len(values) != 4:
            continue
        if values["open_time"] >= values["close_time"]:
            issues.error(
                "OPEN_NOT_BEFORE_CLOSE",
                "open_time must be before close_time (no period crosses midnight).",
                file=file.name, line=row.line, column="close_time",
            )
            continue
        parsed.append(
            HoursRow(
                row.line,
                values["destination_slug"],
                values["day_of_week"],
                values["open_time"],
                values["close_time"],
            )
        )
    return parsed


# --------------------------------------------------------------------------- known closures


@dataclass(frozen=True, slots=True)
class ClosureRow:
    """One known weekly closure (planner 1.2). ``evidence_ids`` is ``None`` for a clear row
    (``day_of_week`` = ``__CLEAR__``: remove every stored closure of the destination)."""

    line: int
    slug: str
    day_of_week: int | None
    evidence_ids: tuple[str, ...] | None

    @property
    def clear(self) -> bool:
        return self.day_of_week is None


@dataclass(frozen=True, slots=True)
class EvidenceEntry:
    evidence_id: str
    destination_slug: str
    field_name: str
    evidence_role: str
    source_type: str


def read_optional_csv(path: Path, columns: tuple[str, ...], issues: Issues) -> CsvFile | None:
    """``read_csv`` for an optional file: ``None`` when it does not exist."""
    if not path.exists():
        return None
    return read_csv(path, columns, issues)


def parse_evidence_ids(value: str) -> tuple[str, ...]:
    ids = tuple(part.strip() for part in value.split("|"))
    if any(not part for part in ids):
        raise CellError("INVALID_EVIDENCE_IDS", "Empty evidence ID in the list.")
    if len(ids) > MAX_EVIDENCE_IDS:
        raise CellError("INVALID_EVIDENCE_IDS", f"At most {MAX_EVIDENCE_IDS} evidence IDs.")
    for part in ids:
        if not EVIDENCE_ID_PATTERN.fullmatch(part):
            raise CellError(
                "INVALID_EVIDENCE_ID",
                f"Evidence ID {shorten(part)!r} must look like EV-0001.",
            )
    if len(set(ids)) != len(ids):
        raise CellError("INVALID_EVIDENCE_IDS", "Evidence IDs must be distinct.")
    if len("|".join(ids)) > 200:
        raise CellError("TOO_LONG", "The evidence ID list exceeds 200 characters.")
    return ids


def parse_closure_rows(file: CsvFile, issues: Issues) -> list[ClosureRow]:
    """Per-cell validation of the known-closures file. A row is either a closure
    (weekday 1–7 plus evidence IDs) or a clear row (``__CLEAR__`` with empty evidence)."""
    parsed: list[ClosureRow] = []
    for row in file.rows:
        where = {"file": file.name, "line": row.line}
        raw_slug = row.cells["destination_slug"]
        raw_day = row.cells["day_of_week"]
        raw_evidence = row.cells["evidence_ids"]
        ok = True
        slug: str | None = None
        if raw_slug == "":
            issues.error("REQUIRED", "A value is required.", column="destination_slug", **where)
            ok = False
        else:
            try:
                slug = _parse_slug(raw_slug)
            except CellError as exc:
                issues.error(exc.code, exc.message, column="destination_slug", **where)
                ok = False
        if raw_day == CLEAR_TOKEN:
            if raw_evidence != "":
                issues.error(
                    "CLEAR_WITH_EVIDENCE",
                    f"A {CLEAR_TOKEN} row removes every stored closure; evidence_ids must be empty.",
                    column="evidence_ids", **where,
                )
                ok = False
            if ok and slug is not None:
                parsed.append(ClosureRow(row.line, slug, None, None))
            continue
        for column, value in (("day_of_week", raw_day), ("evidence_ids", raw_evidence)):
            if contains_reserved_token(value):
                issues.error(
                    "RESERVED_TOKEN",
                    f"The reserved token {CLEAR_TOKEN} is allowed only as the entire "
                    "day_of_week cell.",
                    column=column, **where,
                )
                ok = False
        if not ok:
            continue
        day: int | None = None
        evidence: tuple[str, ...] | None = None
        if raw_day == "":
            issues.error("REQUIRED", "A value is required.", column="day_of_week", **where)
        else:
            try:
                day = parse_int(raw_day, 1, 7)
            except CellError as exc:
                issues.error(exc.code, exc.message, column="day_of_week", **where)
        if raw_evidence == "":
            issues.error(
                "EVIDENCE_REQUIRED",
                "A known closure needs at least one evidence ID.",
                column="evidence_ids", **where,
            )
        else:
            try:
                evidence = parse_evidence_ids(raw_evidence)
            except CellError as exc:
                issues.error(exc.code, exc.message, column="evidence_ids", **where)
        if slug is not None and day is not None and evidence is not None:
            parsed.append(ClosureRow(row.line, slug, day, evidence))
    return parsed


def read_evidence_log(path: Path, issues: Issues) -> dict[str, EvidenceEntry] | None:
    """The curation evidence log, by evidence ID; ``None`` (with an error) if unusable.

    Only the columns needed to check closure evidence are read; the log has more.
    """
    name = "/".join(EVIDENCE_LOG_PATH)
    if not path.is_file():
        issues.error(
            "EVIDENCE_LOG_MISSING",
            f"{KNOWN_CLOSURES_FILE} cites evidence, but {name} was not found in the data "
            "directory.",
            file=name,
        )
        return None
    data = path.read_bytes()
    if len(data) > MAX_FILE_BYTES:
        issues.error("FILE_TOO_LARGE", f"File exceeds {MAX_FILE_BYTES} bytes.", file=name)
        return None
    if data.startswith(b"\xef\xbb\xbf"):
        data = data[3:]
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError:
        issues.error("INVALID_UTF8", "File is not valid UTF-8.", file=name)
        return None
    try:
        reader = csv.DictReader(io.StringIO(text, newline=""), strict=True)
        header = [column.strip() for column in reader.fieldnames or []]
        missing = [column for column in EVIDENCE_LOG_COLUMNS if column not in header]
        if missing:
            issues.error(
                "MISSING_COLUMN",
                f"Missing column(s) {', '.join(missing)}.",
                file=name, line=1,
            )
            return None
        entries: dict[str, EvidenceEntry] = {}
        duplicates: set[str] = set()
        for record in reader:
            cells = {(key or "").strip(): (value or "").strip() for key, value in record.items()}
            evidence_id = cells["evidence_id"]
            if not evidence_id:
                continue
            if evidence_id in entries:
                duplicates.add(evidence_id)
            entries[evidence_id] = EvidenceEntry(
                evidence_id,
                cells["destination_slug"],
                cells["field_name"],
                cells["evidence_role"],
                cells["source_type"],
            )
    except csv.Error as exc:
        issues.error("MALFORMED_CSV", f"Malformed CSV: {exc}.", file=name)
        return None
    for evidence_id in sorted(duplicates):
        # An ambiguous reference cannot be checked; it is rejected where it is cited.
        entries.pop(evidence_id, None)
        issues.warning(
            "EVIDENCE_ID_DUPLICATED",
            f"Evidence ID {evidence_id} appears more than once in {name}.",
            file=name,
        )
    return entries


def check_closure_evidence(
    row: ClosureRow, log: dict[str, EvidenceEntry], issues: Issues
) -> None:
    """Every cited ID exists, belongs to the same destination, records its closures or
    opening hours, and is an external source; at least one is PRIMARY."""
    where = {"file": KNOWN_CLOSURES_FILE, "line": row.line, "column": "evidence_ids"}
    roles: list[str] = []
    for evidence_id in row.evidence_ids or ():
        entry = log.get(evidence_id)
        if entry is None:
            issues.error(
                "EVIDENCE_NOT_FOUND",
                f"Evidence ID {evidence_id} is not in {'/'.join(EVIDENCE_LOG_PATH)}.",
                **where,
            )
            continue
        if entry.destination_slug != row.slug:
            issues.error(
                "EVIDENCE_OTHER_DESTINATION",
                f"Evidence ID {evidence_id} is recorded for {shorten(entry.destination_slug)}, "
                f"not {row.slug}.",
                **where,
            )
            continue
        if entry.field_name not in CLOSURE_EVIDENCE_FIELDS:
            issues.error(
                "EVIDENCE_WRONG_FIELD",
                f"Evidence ID {evidence_id} records {shorten(entry.field_name)}; closure "
                "evidence must record closures or opening_hours.",
                **where,
            )
            continue
        if (
            entry.evidence_role not in CLOSURE_EVIDENCE_ROLES
            or entry.source_type in NON_EXTERNAL_SOURCE_TYPES
        ):
            issues.error(
                "EVIDENCE_NOT_EXTERNAL",
                f"Evidence ID {evidence_id} ({shorten(entry.evidence_role)}, "
                f"{shorten(entry.source_type)}) is not an external source; closure evidence "
                f"must be {', '.join(sorted(CLOSURE_EVIDENCE_ROLES))}.",
                **where,
            )
            continue
        roles.append(entry.evidence_role)
    if roles and len(roles) == len(row.evidence_ids or ()) and CLOSURE_REQUIRED_ROLE not in roles:
        issues.error(
            "EVIDENCE_PRIMARY_REQUIRED",
            f"At least one cited evidence row must be {CLOSURE_REQUIRED_ROLE}.",
            **where,
        )
