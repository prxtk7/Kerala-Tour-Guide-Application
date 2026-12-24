"""Text folding for search and sorting (TECHNICAL_DESIGN §B7.1).

``fold`` is the single application implementation, used by the catalogue importer
(``name_key``, ``search_text``) and by query parsing. The Phase 1.4 migration keeps a
frozen copy; ``tests/test_text_fold.py`` requires both to produce identical output.

Results depend on Python's Unicode tables (``unicodedata.unidata_version``); a test pins
the version so an upgrade is noticed and stored keys are refreshed by the importer.
"""

import unicodedata

# Latin combining-diacritic blocks. Only these marks are removed: Malayalam vowel signs,
# the virama (U+0D4D) and other non-Latin combining characters are kept.
LATIN_MARK_RANGES: tuple[tuple[int, int], ...] = (
    (0x0300, 0x036F),
    (0x1AB0, 0x1AFF),
    (0x1DC0, 0x1DFF),
    (0x20D0, 0x20FF),
    (0xFE20, 0xFE2F),
)

# Importer bound on fold(name) (NAME_KEY_TOO_LONG): every 150-character name without
# compatibility characters folds to at most 300 characters.
NAME_KEY_MAX_LENGTH = 300

UNICODE_VERSION = "15.1.0"


def _is_latin_mark(char: str) -> bool:
    code = ord(char)
    return any(low <= code <= high for low, high in LATIN_MARK_RANGES)


def fold(value: str) -> str:
    """Case- and accent-insensitive form of ``value``.

    1. NFKD; 2. remove Latin accent marks only; 3. ``str.casefold()``; 4. replace each run
    of code points outside the L*/N*/M* categories with one space and strip; 5. NFC.
    """
    value = unicodedata.normalize("NFKD", value)
    value = "".join(char for char in value if not _is_latin_mark(char))
    value = value.casefold()
    out: list[str] = []
    in_gap = False
    for char in value:
        if unicodedata.category(char)[0] in "LNM":
            out.append(char)
            in_gap = False
        elif not in_gap:
            out.append(" ")
            in_gap = True
    return unicodedata.normalize("NFC", "".join(out).strip(" "))


def destination_keys(
    row_id: int,
    slug: str,
    name: str,
    short_description: str | None,
    location_text: str | None,
    description: str | None,
) -> tuple[str, str]:
    """``(name_key, search_text)`` for a stored destination; both always non-empty.

    Identical to the Phase 1.4 migration's backfill: a legacy name that folds to nothing
    (the importer rejects such names) falls back to ``fold(slug)``, then to the id.
    """
    name_key = fold(name or "") or fold(slug or "") or str(row_id)
    parts = [name_key] + [
        fold(part) for part in (short_description, location_text, description) if part
    ]
    return name_key, " ".join(part for part in parts if part)


def build_search_text(
    name: str,
    short_description: str,
    location_text: str | None,
    description: str | None,
) -> str:
    """``search_text``: folded name, short description, location text and description,
    joined by single spaces; NULL or empty parts are omitted."""
    parts = (fold(part) for part in (name, short_description, location_text, description) if part)
    return " ".join(part for part in parts if part)
