"""Unicode folding (TECHNICAL_DESIGN §B7.1): approved cases, Malayalam, idempotence,
length bounds, the Unicode-version pin and parity with the migration's frozen copy."""

import importlib.util
import sys
import unicodedata
from functools import cache
from pathlib import Path
from types import ModuleType
from typing import Callable

import pytest

from app.core.config import BACKEND_DIR
from app.core.text import LATIN_MARK_RANGES, NAME_KEY_MAX_LENGTH, UNICODE_VERSION, build_search_text, fold

MIGRATION_FILE = "20261124_7c1e5a9d2b44_catalogue_phase_1_4.py"


@cache
def migration_module() -> ModuleType:
    """Load the Phase 1.4 migration file directly (it is not an importable package)."""
    path = BACKEND_DIR / "migrations" / "versions" / MIGRATION_FILE
    spec = importlib.util.spec_from_file_location("phase_1_4_migration", path)
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    # The module imports alembic.op lazily inside upgrade(); loading it is side-effect free.
    spec.loader.exec_module(module)
    return module


def frozen_fold() -> Callable[[str], str]:
    return migration_module()._fold  # type: ignore[no-any-return]


DECOMPOSED_O_MACRON = "ō"


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("Kōvalam Beach", "kovalam beach"),
        (f"K{DECOMPOSED_O_MACRON}valam Beach", "kovalam beach"),
        ("ÉDAKKAL", "edakkal"),
        ("Édakkal", "edakkal"),
        ("Straße", "strasse"),
        ("STRASSE", "strasse"),
        ("ẞ", "ss"),
        ("İstanbul", "istanbul"),
        ("Fort Kochi (Fort Cochin)", "fort kochi fort cochin"),
        ("  Munnar\t— Top Station ", "munnar top station"),
        ("a,,,b...c", "a b c"),
        ("ﬃ", "ffi"),
        ("Ⅻ", "xii"),
        ("①", "1"),
        ("Tea — Estate #1!", "tea estate 1"),
        ("___", ""),
        ("", ""),
        ("   ", ""),
        ("​", ""),  # zero-width space is a format character (Cf): a separator
    ],
)
def test_approved_cases(raw: str, expected: str) -> None:
    assert fold(raw) == expected
    assert frozen_fold()(raw) == expected


MALAYALAM_UNCHANGED = [
    "ബീച്ച്",  # virama U+0D4D (a combining mark) kept
    "കൊച്ചി",  # two-part vowel sign U+0D4A
    "കൌ",  # U+0D4C au length mark
    "ൽ",  # chillu letter
    "മൂന്നാർ",
    "തേക്കടി",
]


@pytest.mark.parametrize("text", MALAYALAM_UNCHANGED)
def test_malayalam_is_kept(text: str) -> None:
    assert fold(text) == unicodedata.normalize("NFC", text)


def test_malayalam_two_part_vowel_sign_composed_and_decomposed_fold_identically() -> None:
    composed = "കൊ"  # കൊ
    decomposed = "കൊ"
    assert fold(composed) == fold(decomposed) == composed


def test_malayalam_mixed_with_latin_and_punctuation() -> None:
    assert fold("Kōchi (കൊച്ചി)!") == "kochi കൊച്ചി"


def test_naive_mark_stripping_would_corrupt_malayalam() -> None:
    """Regression guard: removing every combining mark (category M*) breaks Malayalam."""
    naive = "".join(
        c for c in unicodedata.normalize("NFKD", "ബീച്ച്") if not unicodedata.category(c).startswith("M")
    )
    assert naive != "ബീച്ച്"
    assert fold("ബീച്ച്") == "ബീച്ച്"


@pytest.mark.parametrize(
    "text",
    ["Kōvalam", "Straße", "ബീച്ച്", "  x  y  ", "ﬃ Ⅻ", "ᾀ", "İ", "Ǆ", "ꭰ", "aͅb"],
)
def test_idempotent(text: str) -> None:
    once = fold(text)
    assert fold(once) == once


def test_search_text_joins_non_empty_parts() -> None:
    assert build_search_text("Kōvalam", "Beach.", None, "") == "kovalam beach"
    assert build_search_text("A", "B", "C — D", "E") == "a b c d e"
    assert build_search_text("A", "!!!", None, None) == "a"


def test_unicode_version_is_pinned() -> None:
    """A Python upgrade that changes the Unicode tables must be reviewed: update the pin,
    then run the importer, which recomputes every stored key (§B7.1)."""
    assert unicodedata.unidata_version == UNICODE_VERSION


# --------------------------------------------------------------------------- length


def test_name_of_150_sharp_s_folds_to_exactly_the_bound() -> None:
    assert len(fold("ß" * 150)) == NAME_KEY_MAX_LENGTH


def test_worst_case_expansion_per_code_point() -> None:
    assert len(fold("ﷺ")) == 18
    assert len(fold("ﷺ").encode()) == 33
    assert len(fold("ﷺ" * 150)) == 2700


# --------------------------------------------------------------------------- exhaustive


def _assigned_code_points() -> list[str]:
    return [
        chr(code)
        for code in range(sys.maxunicode + 1)
        if not 0xD800 <= code <= 0xDFFF and unicodedata.category(chr(code)) != "Cn"
    ]


def _is_latin_mark(char: str) -> bool:
    return any(low <= ord(char) <= high for low, high in LATIN_MARK_RANGES)


def test_every_code_point_parity_idempotence_and_bounds() -> None:
    """Over every assigned code point: the frozen migration copy agrees with the
    application, folding is idempotent, no Latin mark survives, and expansion stays within
    the documented bounds (≤ 18 characters; ≤ 2 without a compatibility decomposition)."""
    frozen = frozen_fold()
    mismatches: list[str] = []
    for char in _assigned_code_points():
        folded = fold(char)
        if frozen(char) != folded or fold(folded) != folded:
            mismatches.append(f"U+{ord(char):04X}")
            continue
        assert not any(_is_latin_mark(c) for c in folded), f"U+{ord(char):04X}"
        assert len(folded) <= 18, f"U+{ord(char):04X}"
        if unicodedata.normalize("NFKC", char) == char:
            assert len(folded) <= 2, f"U+{ord(char):04X}"
    assert mismatches == []


def test_migration_file_does_not_import_application_code() -> None:
    import ast

    source = (BACKEND_DIR / "migrations" / "versions" / MIGRATION_FILE).read_text(encoding="utf-8")
    modules = set()
    for node in ast.walk(ast.parse(source)):
        if isinstance(node, ast.Import):
            modules |= {alias.name for alias in node.names}
        elif isinstance(node, ast.ImportFrom):
            modules.add(node.module or "")
    assert modules == {"unicodedata", "typing", "sqlalchemy", "alembic"}


def test_migration_file_exists() -> None:
    assert Path(BACKEND_DIR / "migrations" / "versions" / MIGRATION_FILE).is_file()


# --------------------------------------------------------------------------- ZWJ/ZWNJ evidence
# Why the importer canonicalises the six legacy chillu sequences and rejects every other
# ZWJ/ZWNJ (TECHNICAL_DESIGN §B8.1): passing joiners to this (unchanged) fold would break
# identity and search. These tests pin the evidence.

LEGACY_TO_ATOMIC_CHILLU = {
    "ണ": "ൺ",  # NNA -> chillu NN
    "ന": "ൻ",  # NA  -> chillu N
    "ര": "ർ",  # RA  -> chillu RR
    "ല": "ൽ",  # LA  -> chillu L
    "ള": "ൾ",  # LLA -> chillu LL
    "ക": "ൿ",  # KA  -> chillu K
}


@pytest.mark.parametrize(("consonant", "atomic"), LEGACY_TO_ATOMIC_CHILLU.items())
def test_legacy_chillu_is_not_equivalent_to_atomic_chillu(consonant: str, atomic: str) -> None:
    legacy = consonant + "്‍"
    assert unicodedata.decomposition(atomic) == ""  # no canonical/compatibility mapping
    assert unicodedata.normalize("NFC", legacy) != atomic
    assert unicodedata.normalize("NFKC", legacy) != atomic
    assert fold(legacy) != fold(atomic)  # same word, different keys: duplicate check misses


def test_joiners_are_separators_in_fold() -> None:
    assert unicodedata.category("‍") == unicodedata.category("‌") == "Cf"
    assert fold("അവന്‍കൾ") == "അവന് കൾ"  # one word becomes two search terms
    assert fold("ക്‌ക") == "ക് ക"
    assert fold("ക്ക") == "ക്ക"
    # The frozen migration copy behaves identically (no migration impact today).
    assert frozen_fold()("അവന്‍കൾ") == fold("അവന്‍കൾ")
