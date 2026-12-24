"""catalogue phase 1.4: seven destination columns, derived search keys and sort index

Revision ID: 7c1e5a9d2b44
Revises: 4dbfc1ccb262
Create Date: 2026-11-24 10:00:00.000000

TECHNICAL_DESIGN §B9. The destinations table may already contain rows; it is never
assumed empty.

1. Add ``location_text``, ``website_url``, ``image_alt_text``, ``image_source_url`` and
   ``source_retrieved_on`` as nullable columns (no backfill: no truthful values exist).
2. Add ``name_key`` and ``search_text`` as nullable TEXT columns.
3. Backfill every existing destination with the frozen ``_fold`` below. If ``fold(name)``
   is empty (a punctuation-only legacy name), ``fold(slug)`` is used, so the CHECKs hold.
4. Make both NOT NULL, add the ``<> ''`` CHECKs and the ``(is_active, name_key, id)``
   index. On SQLite this rebuilds the table (batch mode, foreign keys off, then
   ``PRAGMA foreign_key_check`` in env.py); the full table definition is supplied so every
   existing constraint is recreated exactly.

``_fold`` is a frozen copy of ``app.core.text.fold`` as of Phase 1.4. It is deliberately
copied, not imported, so later application changes cannot alter this migration.
``tests/test_text_fold.py`` requires it to match the application over every assigned
code point. This file must not import application code.
"""

import unicodedata
from typing import Sequence, Union

import sqlalchemy as sa
from alembic import context, op

# revision identifiers, used by Alembic.
revision: str = "7c1e5a9d2b44"
down_revision: Union[str, Sequence[str], None] = "4dbfc1ccb262"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


# --------------------------------------------------------------------------- frozen fold

_LATIN_MARK_RANGES = (
    (0x0300, 0x036F),
    (0x1AB0, 0x1AFF),
    (0x1DC0, 0x1DFF),
    (0x20D0, 0x20FF),
    (0xFE20, 0xFE2F),
)


def _fold(value: str) -> str:
    value = unicodedata.normalize("NFKD", value)
    value = "".join(
        char
        for char in value
        if not any(low <= ord(char) <= high for low, high in _LATIN_MARK_RANGES)
    )
    value = value.casefold()
    out = []
    in_gap = False
    for char in value:
        if unicodedata.category(char)[0] in "LNM":
            out.append(char)
            in_gap = False
        elif not in_gap:
            out.append(" ")
            in_gap = True
    return unicodedata.normalize("NFC", "".join(out).strip(" "))


def _derived_keys(
    row_id: int,
    slug: str,
    name: str,
    short_description: str | None,
    location_text: str | None,
    description: str | None,
) -> tuple[str, str]:
    """(name_key, search_text) for one legacy row; both are always non-empty."""
    name_key = _fold(name or "") or _fold(slug or "") or str(row_id)
    parts = [name_key] + [
        _fold(part) for part in (short_description, location_text, description) if part
    ]
    return name_key, " ".join(part for part in parts if part)


# --------------------------------------------------------------------------- table definitions

_DISTRICTS = (
    "THIRUVANANTHAPURAM", "KOLLAM", "PATHANAMTHITTA", "ALAPPUZHA", "KOTTAYAM", "IDUKKI",
    "ERNAKULAM", "THRISSUR", "PALAKKAD", "MALAPPURAM", "KOZHIKODE", "WAYANAD", "KANNUR",
    "KASARAGOD",
)


def _destinations_table(phase_1_4: bool) -> sa.Table:
    """The full ``destinations`` definition before (False) or after (True) this revision.

    Passed to SQLite batch mode as ``copy_from`` so the rebuilt table keeps every column
    type, default, CHECK and foreign key exactly (reflection alone does not guarantee it).
    """
    # Same naming convention as the application metadata (frozen copy), so the enum
    # CHECKs keep their names (ck_destinations_district, …). Explicit names use op.f().
    metadata = sa.MetaData(
        naming_convention={
            "ix": "ix_%(table_name)s_%(column_0_N_name)s",
            "uq": "uq_%(table_name)s_%(column_0_N_name)s",
            "ck": "ck_%(table_name)s_%(constraint_name)s",
            "fk": "fk_%(table_name)s_%(column_0_name)s_%(referred_table_name)s",
            "pk": "pk_%(table_name)s",
        }
    )
    columns: list[sa.Column] = [
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("slug", sa.String(length=100), nullable=False),
        sa.Column("name", sa.String(length=150), nullable=False),
        sa.Column("short_description", sa.String(length=300), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column(
            "district",
            sa.Enum(*_DISTRICTS, name="district", native_enum=False, create_constraint=True, length=20),
            nullable=False,
        ),
        sa.Column("primary_category_id", sa.Integer(), nullable=False),
        sa.Column("latitude", sa.Float(), nullable=False),
        sa.Column("longitude", sa.Float(), nullable=False),
        sa.Column("typical_visit_minutes", sa.Integer(), nullable=True),
        sa.Column(
            "opening_hours_status",
            sa.Enum(
                "VERIFIED", "UNVERIFIED", "UNKNOWN", "ALWAYS_OPEN",
                name="opening_hours_status", native_enum=False, create_constraint=True, length=12,
            ),
            server_default="UNKNOWN",
            nullable=False,
        ),
        sa.Column(
            "entry_fee_status",
            sa.Enum(
                "FREE", "PAID", "VARIES", "UNKNOWN",
                name="entry_fee_status", native_enum=False, create_constraint=True, length=8,
            ),
            server_default="UNKNOWN",
            nullable=False,
        ),
        sa.Column("entry_fee_domestic_adult_inr", sa.Integer(), nullable=True),
        sa.Column("entry_fee_foreign_adult_inr", sa.Integer(), nullable=True),
        sa.Column("notes", sa.Text(), nullable=True),
        sa.Column("image_ref", sa.String(length=500), nullable=True),
        sa.Column("image_attribution", sa.String(length=300), nullable=True),
        sa.Column("image_licence", sa.String(length=100), nullable=True),
        sa.Column("source_name", sa.String(length=200), nullable=False),
        sa.Column("source_url", sa.String(length=500), nullable=True),
        sa.Column("last_verified_on", sa.Date(), nullable=True),
        sa.Column("is_active", sa.Boolean(), server_default=sa.text("(true)"), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
    ]
    constraints: list[sa.Constraint] = [
        sa.CheckConstraint(
            "entry_fee_domestic_adult_inr IS NULL OR entry_fee_domestic_adult_inr >= 0",
            name=op.f("ck_destinations_fee_domestic_non_negative"),
        ),
        sa.CheckConstraint(
            "entry_fee_foreign_adult_inr IS NULL OR entry_fee_foreign_adult_inr >= 0",
            name=op.f("ck_destinations_fee_foreign_non_negative"),
        ),
        sa.CheckConstraint(
            "entry_fee_status = 'PAID' OR "
            "(entry_fee_domestic_adult_inr IS NULL AND entry_fee_foreign_adult_inr IS NULL)",
            name=op.f("ck_destinations_fee_amounts_only_when_paid"),
        ),
        sa.CheckConstraint(
            "image_ref IS NULL OR (image_attribution IS NOT NULL AND image_licence IS NOT NULL)",
            name=op.f("ck_destinations_image_requires_attribution"),
        ),
        sa.CheckConstraint("latitude BETWEEN -90 AND 90", name=op.f("ck_destinations_latitude_range")),
        sa.CheckConstraint("longitude BETWEEN -180 AND 180", name=op.f("ck_destinations_longitude_range")),
        sa.CheckConstraint(
            "slug = lower(slug) AND length(slug) > 0", name=op.f("ck_destinations_slug_lower_case")
        ),
        sa.CheckConstraint(
            "typical_visit_minutes IS NULL OR typical_visit_minutes BETWEEN 10 AND 600",
            name=op.f("ck_destinations_typical_visit_minutes_range"),
        ),
        sa.CheckConstraint(
            "opening_hours_status <> 'VERIFIED' OR last_verified_on IS NOT NULL",
            name=op.f("ck_destinations_verified_hours_require_date"),
        ),
        sa.ForeignKeyConstraint(
            ["primary_category_id"], ["categories.id"],
            name=op.f("fk_destinations_primary_category_id_categories"), ondelete="RESTRICT",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_destinations")),
        sa.UniqueConstraint("slug", name=op.f("uq_destinations_slug")),
    ]
    if phase_1_4:
        columns += [
            sa.Column("location_text", sa.String(length=200), nullable=True),
            sa.Column("website_url", sa.String(length=500), nullable=True),
            sa.Column("image_alt_text", sa.String(length=200), nullable=True),
            sa.Column("image_source_url", sa.String(length=500), nullable=True),
            sa.Column("source_retrieved_on", sa.Date(), nullable=True),
            sa.Column("name_key", sa.Text(), nullable=True),
            sa.Column("search_text", sa.Text(), nullable=True),
        ]
    table = sa.Table("destinations", metadata, *columns, *constraints)
    sa.Index(op.f("ix_destinations_is_active_district"), table.c.is_active, table.c.district)
    return table


# --------------------------------------------------------------------------- migration

_PLAIN_COLUMNS = (
    ("location_text", sa.String(length=200)),
    ("website_url", sa.String(length=500)),
    ("image_alt_text", sa.String(length=200)),
    ("image_source_url", sa.String(length=500)),
    ("source_retrieved_on", sa.Date()),
)
_DERIVED_COLUMNS = ("name_key", "search_text")
_ADDED_COLUMNS = tuple(name for name, _ in _PLAIN_COLUMNS) + _DERIVED_COLUMNS


def _backfill(bind: sa.Connection) -> None:
    """Step 3: derived keys for every existing destination."""
    destinations = sa.table(
        "destinations",
        sa.column("id", sa.Integer()),
        sa.column("slug", sa.String()),
        sa.column("name", sa.String()),
        sa.column("short_description", sa.String()),
        sa.column("location_text", sa.String()),
        sa.column("description", sa.Text()),
        sa.column("name_key", sa.Text()),
        sa.column("search_text", sa.Text()),
    )
    rows = bind.execute(
        sa.select(
            destinations.c.id,
            destinations.c.slug,
            destinations.c.name,
            destinations.c.short_description,
            destinations.c.location_text,
            destinations.c.description,
        ).order_by(destinations.c.id)
    ).all()
    for row in rows:
        name_key, search_text = _derived_keys(
            row.id, row.slug, row.name, row.short_description, row.location_text, row.description
        )
        bind.execute(
            sa.update(destinations)
            .where(destinations.c.id == row.id)
            .values(name_key=name_key, search_text=search_text)
        )


def upgrade() -> None:
    """Upgrade schema."""
    is_sqlite = op.get_context().dialect.name == "sqlite"

    # Steps 1–2: nullable columns (native ALTER TABLE ADD COLUMN; no rebuild).
    for name, type_ in _PLAIN_COLUMNS:
        op.add_column("destinations", sa.Column(name, type_, nullable=True))
    for name in _DERIVED_COLUMNS:
        op.add_column("destinations", sa.Column(name, sa.Text(), nullable=True))

    # Step 3: backfill every existing row (the table is never assumed empty).
    if context.is_offline_mode():
        # Offline SQL (``alembic upgrade --sql``) cannot run the Python fold, so the
        # rendered script is valid only for an empty destinations table (a fresh
        # PostgreSQL database is migrated empty and filled by the importer, §A9).
        op.execute(
            "-- Phase 1.4 backfill skipped in offline mode: "
            "valid only for an empty destinations table"
        )
    else:
        _backfill(op.get_bind())

    # Step 4: NOT NULL, CHECKs and index. On SQLite the table is rebuilt from the full
    # definition so every pre-existing constraint is recreated exactly.
    batch_args = {"copy_from": _destinations_table(phase_1_4=True)} if is_sqlite else {}
    with op.batch_alter_table("destinations", schema=None, **batch_args) as batch_op:
        batch_op.alter_column("name_key", existing_type=sa.Text(), nullable=False)
        batch_op.alter_column("search_text", existing_type=sa.Text(), nullable=False)
        batch_op.create_check_constraint(
            op.f("ck_destinations_name_key_not_empty"), "name_key <> ''"
        )
        batch_op.create_check_constraint(
            op.f("ck_destinations_search_text_not_empty"), "search_text <> ''"
        )
        batch_op.create_index(
            op.f("ix_destinations_is_active_name_key_id"),
            ["is_active", "name_key", "id"],
            unique=False,
        )


def downgrade() -> None:
    """Downgrade schema: drop what this revision added; all other data is kept."""
    if op.get_context().dialect.name == "sqlite":
        # One rebuild from the full definition: keeps every other column's data and every
        # pre-existing constraint. The Phase 1.4 CHECKs and index are not in ``copy_from``,
        # so the rebuilt table does not get them.
        with op.batch_alter_table(
            "destinations",
            schema=None,
            copy_from=_destinations_table(phase_1_4=True),
            recreate="always",
        ) as batch_op:
            for name in reversed(_ADDED_COLUMNS):
                batch_op.drop_column(name)
        return
    op.drop_index(op.f("ix_destinations_is_active_name_key_id"), table_name="destinations")
    op.drop_constraint(op.f("ck_destinations_search_text_not_empty"), "destinations", type_="check")
    op.drop_constraint(op.f("ck_destinations_name_key_not_empty"), "destinations", type_="check")
    for name in reversed(_ADDED_COLUMNS):
        op.drop_column("destinations", name)
