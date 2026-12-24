"""Destination catalogue: ``categories``, ``destinations``, ``destination_categories``,
``destination_opening_hours`` (TECHNICAL_DESIGN §B4.4–B4.7)."""

from __future__ import annotations

from datetime import date, datetime, time

from sqlalchemy import (
    Boolean,
    CheckConstraint,
    Column,
    Date,
    Float,
    ForeignKey,
    Index,
    Integer,
    SmallInteger,
    String,
    Table,
    Text,
    UniqueConstraint,
    text,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship
from sqlalchemy.types import Time

from app.db.base import Base
from app.db.models.enums import EntryFeeStatus, OpeningHoursStatus
from app.db.types import UTCDateTime, enum_type, utc_now
from app.reference import District

destination_categories = Table(
    "destination_categories",
    Base.metadata,
    Column("destination_id", ForeignKey("destinations.id", ondelete="CASCADE"), primary_key=True),
    Column("category_id", ForeignKey("categories.id", ondelete="RESTRICT"), primary_key=True),
    Index(None, "category_id", "destination_id"),
)


class Category(Base):
    __tablename__ = "categories"
    __table_args__ = (
        # Full pattern ^[A-Z][A-Z_]*$ is validated by the importer; REGEXP is not
        # portable between SQLite and PostgreSQL. The DB guarantees upper case.
        CheckConstraint("code = upper(code) AND length(code) > 0", name="code_upper_case"),
        CheckConstraint(
            "default_visit_minutes BETWEEN 15 AND 480", name="default_visit_minutes_range"
        ),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    code: Mapped[str] = mapped_column(String(30), unique=True)
    name: Mapped[str] = mapped_column(String(50))
    default_visit_minutes: Mapped[int] = mapped_column(Integer)
    display_order: Mapped[int] = mapped_column(Integer, default=0, server_default=text("0"))


class Destination(Base):
    __tablename__ = "destinations"
    __table_args__ = (
        # Full slug pattern ^[a-z0-9]+(-[a-z0-9]+)*$ is validated by the importer.
        CheckConstraint("slug = lower(slug) AND length(slug) > 0", name="slug_lower_case"),
        CheckConstraint("latitude BETWEEN -90 AND 90", name="latitude_range"),
        CheckConstraint("longitude BETWEEN -180 AND 180", name="longitude_range"),
        CheckConstraint(
            "typical_visit_minutes IS NULL OR typical_visit_minutes BETWEEN 10 AND 600",
            name="typical_visit_minutes_range",
        ),
        CheckConstraint(
            "entry_fee_domestic_adult_inr IS NULL OR entry_fee_domestic_adult_inr >= 0",
            name="fee_domestic_non_negative",
        ),
        CheckConstraint(
            "entry_fee_foreign_adult_inr IS NULL OR entry_fee_foreign_adult_inr >= 0",
            name="fee_foreign_non_negative",
        ),
        CheckConstraint(
            "entry_fee_status = 'PAID' OR "
            "(entry_fee_domestic_adult_inr IS NULL AND entry_fee_foreign_adult_inr IS NULL)",
            name="fee_amounts_only_when_paid",
        ),
        CheckConstraint(
            "image_ref IS NULL OR (image_attribution IS NOT NULL AND image_licence IS NOT NULL)",
            name="image_requires_attribution",
        ),
        CheckConstraint(
            "opening_hours_status <> 'VERIFIED' OR last_verified_on IS NOT NULL",
            name="verified_hours_require_date",
        ),
        # Phase 1.4: derived search/sort keys are never empty (§B4.5, §B7.1).
        CheckConstraint("name_key <> ''", name="name_key_not_empty"),
        CheckConstraint("search_text <> ''", name="search_text_not_empty"),
        Index(None, "is_active", "district"),
        Index(None, "is_active", "name_key", "id"),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    slug: Mapped[str] = mapped_column(String(100), unique=True)
    name: Mapped[str] = mapped_column(String(150))
    short_description: Mapped[str] = mapped_column(String(300))
    description: Mapped[str | None] = mapped_column(Text)
    district: Mapped[District] = mapped_column(enum_type(District, name="district", length=20))
    primary_category_id: Mapped[int] = mapped_column(
        ForeignKey("categories.id", ondelete="RESTRICT")
    )
    latitude: Mapped[float] = mapped_column(Float)
    longitude: Mapped[float] = mapped_column(Float)
    location_text: Mapped[str | None] = mapped_column(String(200))
    typical_visit_minutes: Mapped[int | None] = mapped_column(Integer)
    opening_hours_status: Mapped[OpeningHoursStatus] = mapped_column(
        enum_type(OpeningHoursStatus, name="opening_hours_status", length=12),
        default=OpeningHoursStatus.UNKNOWN,
        server_default=OpeningHoursStatus.UNKNOWN.value,
    )
    entry_fee_status: Mapped[EntryFeeStatus] = mapped_column(
        enum_type(EntryFeeStatus, name="entry_fee_status", length=8),
        default=EntryFeeStatus.UNKNOWN,
        server_default=EntryFeeStatus.UNKNOWN.value,
    )
    entry_fee_domestic_adult_inr: Mapped[int | None] = mapped_column(Integer)
    entry_fee_foreign_adult_inr: Mapped[int | None] = mapped_column(Integer)
    notes: Mapped[str | None] = mapped_column(Text)
    website_url: Mapped[str | None] = mapped_column(String(500))
    # Relative path into application-controlled image storage, resolved against
    # IMAGE_BASE_URL; never an external URL (§B4.5, §B6).
    image_ref: Mapped[str | None] = mapped_column(String(500))
    image_attribution: Mapped[str | None] = mapped_column(String(300))
    image_licence: Mapped[str | None] = mapped_column(String(100))
    image_alt_text: Mapped[str | None] = mapped_column(String(200))
    # External provenance page of the image; never used to display it.
    image_source_url: Mapped[str | None] = mapped_column(String(500))
    source_name: Mapped[str] = mapped_column(String(200))
    source_url: Mapped[str | None] = mapped_column(String(500))
    source_retrieved_on: Mapped[date | None] = mapped_column(Date)
    last_verified_on: Mapped[date | None] = mapped_column(Date)
    is_active: Mapped[bool] = mapped_column(Boolean, default=True, server_default=text("true"))
    # Internal, derived (§B7.1): written only by the importer and the migration; never
    # exposed. TEXT because folding can lengthen text; the importer bounds name_key.
    name_key: Mapped[str] = mapped_column(Text)
    search_text: Mapped[str] = mapped_column(Text)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utc_now)
    updated_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utc_now, onupdate=utc_now)

    primary_category: Mapped[Category] = relationship()
    categories: Mapped[list[Category]] = relationship(
        secondary=destination_categories, order_by="Category.display_order"
    )
    opening_hours: Mapped[list[DestinationOpeningHours]] = relationship(
        back_populates="destination",
        cascade="all, delete-orphan",
        passive_deletes=True,
        order_by="(DestinationOpeningHours.day_of_week, DestinationOpeningHours.open_time)",
    )
    known_closures: Mapped[list[DestinationKnownClosure]] = relationship(
        back_populates="destination",
        cascade="all, delete-orphan",
        passive_deletes=True,
        order_by="DestinationKnownClosure.day_of_week",
    )


class DestinationKnownClosure(Base):
    """A weekly closure day published by a cited source (planner 1.2).

    Independent of ``opening_hours_status``: a known closure is a published fact about one
    weekday, not a verified schedule, so it never makes the hours VERIFIED. The importer
    requires evidence references and rejects a closure on a weekday that also has
    opening-hours rows; the database enforces the weekday range and one row per day.
    """

    __tablename__ = "destination_known_closures"
    __table_args__ = (
        CheckConstraint("day_of_week BETWEEN 1 AND 7", name="day_of_week_range"),
        CheckConstraint("evidence_ids <> ''", name="evidence_ids_not_empty"),
        UniqueConstraint(
            "destination_id", "day_of_week", name="uq_destination_known_closures_destination_day"
        ),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    destination_id: Mapped[int] = mapped_column(
        ForeignKey("destinations.id", ondelete="CASCADE")
    )
    day_of_week: Mapped[int] = mapped_column(SmallInteger)
    # Pipe-separated evidence IDs (data/curation/evidence_log.csv), e.g. "EV-0144|EV-0146".
    evidence_ids: Mapped[str] = mapped_column(String(200))

    destination: Mapped[Destination] = relationship(back_populates="known_closures")


class DestinationOpeningHours(Base):
    __tablename__ = "destination_opening_hours"
    __table_args__ = (
        CheckConstraint("day_of_week BETWEEN 1 AND 7", name="day_of_week_range"),
        CheckConstraint("open_time < close_time", name="open_before_close"),
        # Its (destination_id, day_of_week) prefix also serves the lookup index in §B7.
        # Explicit name: the convention-generated name is 65 characters, over
        # PostgreSQL's 63-character identifier limit (it would be renamed there).
        UniqueConstraint(
            "destination_id",
            "day_of_week",
            "open_time",
            name="uq_destination_opening_hours_destination_day_open",
        ),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    destination_id: Mapped[int] = mapped_column(
        ForeignKey("destinations.id", ondelete="CASCADE")
    )
    day_of_week: Mapped[int] = mapped_column(SmallInteger)
    open_time: Mapped[time] = mapped_column(Time)
    close_time: Mapped[time] = mapped_column(Time)

    destination: Mapped[Destination] = relationship(back_populates="opening_hours")
