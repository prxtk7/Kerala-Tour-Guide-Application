"""add destination_known_closures (planner 1.2: known weekly closures)

Revision ID: b3e9f2a71c58
Revises: 7c1e5a9d2b44
Create Date: 2026-12-23 11:00:00.000000

Adds one new table and nothing else: no existing table, column, constraint or row is
changed, so every destination and opening-hours row is preserved. The table starts empty;
closures are written only by the catalogue importer from the canonical
``destination_known_closures.csv`` file.

A known closure is a weekday on which a cited source says the destination is closed. It is
independent of ``destinations.opening_hours_status`` (it never marks hours VERIFIED). The
importer enforces evidence references and rejects a closure on a weekday that also has
opening-hours rows; the database enforces the weekday range, non-empty evidence and one row
per destination and weekday. The unique constraint's ``destination_id`` prefix also serves
the CASCADE foreign key.

Downgrade drops the table (closure rows are lost; they can be re-imported from the CSV).
"""

from typing import Sequence, Union

import sqlalchemy as sa
from alembic import op

# revision identifiers, used by Alembic.
revision: str = "b3e9f2a71c58"
down_revision: Union[str, Sequence[str], None] = "7c1e5a9d2b44"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    """Upgrade schema."""
    op.create_table(
        "destination_known_closures",
        sa.Column("id", sa.Integer(), nullable=False),
        sa.Column("destination_id", sa.Integer(), nullable=False),
        sa.Column("day_of_week", sa.SmallInteger(), nullable=False),
        sa.Column("evidence_ids", sa.String(length=200), nullable=False),
        sa.CheckConstraint(
            "day_of_week BETWEEN 1 AND 7",
            name=op.f("ck_destination_known_closures_day_of_week_range"),
        ),
        sa.CheckConstraint(
            "evidence_ids <> ''",
            name=op.f("ck_destination_known_closures_evidence_ids_not_empty"),
        ),
        sa.ForeignKeyConstraint(
            ["destination_id"],
            ["destinations.id"],
            name=op.f("fk_destination_known_closures_destination_id_destinations"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_destination_known_closures")),
        sa.UniqueConstraint(
            "destination_id",
            "day_of_week",
            name="uq_destination_known_closures_destination_day",
        ),
    )


def downgrade() -> None:
    """Downgrade schema."""
    op.drop_table("destination_known_closures")
