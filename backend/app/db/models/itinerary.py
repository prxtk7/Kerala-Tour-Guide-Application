"""Saved plans: ``itineraries``, ``itinerary_days``, ``itinerary_stops`` (TECHNICAL_DESIGN §B4.8–B4.10).

Ownership integrity: a stop's day must belong to the same itinerary as the stop. This
is enforced in the database by a composite foreign key
``(itinerary_day_id, itinerary_id) -> itinerary_days(id, itinerary_id)``, so a stop
can never be attached to a day of another (possibly another user's) itinerary.
"""

from __future__ import annotations

from datetime import date, datetime, time
from typing import TYPE_CHECKING, Any

from sqlalchemy import (
    JSON,
    CheckConstraint,
    Date,
    Float,
    ForeignKey,
    ForeignKeyConstraint,
    Index,
    Integer,
    SmallInteger,
    String,
    UniqueConstraint,
    text,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship
from sqlalchemy.types import Time

from app.db.base import Base
from app.db.models.enums import (
    FeasibilityStatus,
    Pace,
    StopPriority,
    StopStatus,
    TravelDurationSource,
    TripStyle,
)
from app.db.types import UTCDateTime, enum_type, utc_now

if TYPE_CHECKING:
    from app.db.models.catalogue import Destination
    from app.db.models.user import User


class Itinerary(Base):
    __tablename__ = "itineraries"
    __table_args__ = (
        CheckConstraint("start_date <= end_date", name="date_range_order"),
        CheckConstraint("version >= 1", name="version_positive"),
        Index(None, "user_id", "created_at"),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"))
    title: Mapped[str] = mapped_column(String(100))
    start_date: Mapped[date] = mapped_column(Date)
    end_date: Mapped[date] = mapped_column(Date)
    start_location_label: Mapped[str] = mapped_column(String(120))
    start_latitude: Mapped[float] = mapped_column(Float)
    start_longitude: Mapped[float] = mapped_column(Float)
    trip_style: Mapped[TripStyle] = mapped_column(enum_type(TripStyle, name="trip_style", length=10))
    pace: Mapped[Pace] = mapped_column(enum_type(Pace, name="pace", length=10))
    feasibility_status: Mapped[FeasibilityStatus] = mapped_column(
        enum_type(FeasibilityStatus, name="feasibility_status", length=25)
    )
    algorithm_version: Mapped[str] = mapped_column(String(40))
    version: Mapped[int] = mapped_column(Integer, default=1, server_default=text("1"))
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utc_now)
    updated_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utc_now, onupdate=utc_now)

    user: Mapped[User] = relationship(back_populates="itineraries")
    days: Mapped[list[ItineraryDay]] = relationship(
        back_populates="itinerary",
        cascade="all, delete-orphan",
        passive_deletes=True,
        order_by="ItineraryDay.day_number",
    )
    stops: Mapped[list[ItineraryStop]] = relationship(
        back_populates="itinerary",
        cascade="all, delete-orphan",
        passive_deletes=True,
        order_by="ItineraryStop.id",
    )


class ItineraryDay(Base):
    __tablename__ = "itinerary_days"
    __table_args__ = (
        CheckConstraint("day_number >= 1", name="day_number_positive"),
        CheckConstraint("day_start_time < day_end_time", name="day_window_order"),
        UniqueConstraint("itinerary_id", "day_number"),
        # Target of the composite foreign key from itinerary_stops (ownership integrity).
        UniqueConstraint("id", "itinerary_id"),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    itinerary_id: Mapped[int] = mapped_column(ForeignKey("itineraries.id", ondelete="CASCADE"))
    day_number: Mapped[int] = mapped_column(SmallInteger)
    date: Mapped[date] = mapped_column(Date)
    day_start_time: Mapped[time] = mapped_column(Time)
    day_end_time: Mapped[time] = mapped_column(Time)
    return_travel_minutes: Mapped[int | None] = mapped_column(Integer)
    return_drive_minutes: Mapped[int | None] = mapped_column(Integer)
    return_distance_meters: Mapped[int | None] = mapped_column(Integer)
    return_duration_source: Mapped[TravelDurationSource | None] = mapped_column(
        enum_type(TravelDurationSource, name="return_duration_source", length=10)
    )
    issues: Mapped[list[Any]] = mapped_column(JSON, default=list, server_default=text("'[]'"))

    itinerary: Mapped[Itinerary] = relationship(back_populates="days")
    # Deleting a day deletes its stops, matching ON DELETE CASCADE whether or not the
    # collection is loaded. Without the "delete" cascade, SQLAlchemy would instead set
    # itinerary_day_id = NULL on loaded stops. No "delete-orphan": removing a stop from
    # a day must not delete it (it still belongs to the itinerary); unscheduling also
    # requires status/sequence/time changes, which the CHECK constraint enforces.
    stops: Mapped[list[ItineraryStop]] = relationship(
        back_populates="day",
        foreign_keys="ItineraryStop.itinerary_day_id",
        cascade="all, delete",
        passive_deletes=True,
        order_by="ItineraryStop.sequence_number",
    )


class ItineraryStop(Base):
    __tablename__ = "itinerary_stops"
    __table_args__ = (
        ForeignKeyConstraint(
            ["itinerary_day_id", "itinerary_id"],
            ["itinerary_days.id", "itinerary_days.itinerary_id"],
            ondelete="CASCADE",
        ),
        UniqueConstraint("itinerary_id", "destination_id"),
        UniqueConstraint("itinerary_day_id", "sequence_number"),
        CheckConstraint(
            "(status = 'SCHEDULED' AND itinerary_day_id IS NOT NULL AND sequence_number IS NOT NULL"
            " AND arrival_time IS NOT NULL AND departure_time IS NOT NULL)"
            " OR (status = 'UNSCHEDULED' AND itinerary_day_id IS NULL AND sequence_number IS NULL)",
            name="status_matches_schedule",
        ),
        CheckConstraint(
            "sequence_number IS NULL OR sequence_number >= 1", name="sequence_number_positive"
        ),
        CheckConstraint("wait_minutes IS NULL OR wait_minutes >= 0", name="wait_non_negative"),
        CheckConstraint(
            "visit_minutes IS NULL OR visit_minutes BETWEEN 10 AND 600", name="visit_minutes_range"
        ),
        CheckConstraint(
            "visit_minutes_override IS NULL OR visit_minutes_override BETWEEN 10 AND 600",
            name="visit_override_range",
        ),
        CheckConstraint(
            "travel_minutes_from_previous IS NULL OR travel_minutes_from_previous >= 0",
            name="travel_non_negative",
        ),
        CheckConstraint(
            "drive_minutes_from_previous IS NULL OR drive_minutes_from_previous >= 0",
            name="drive_non_negative",
        ),
        CheckConstraint(
            "distance_meters_from_previous IS NULL OR distance_meters_from_previous >= 0",
            name="distance_non_negative",
        ),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    itinerary_id: Mapped[int] = mapped_column(ForeignKey("itineraries.id", ondelete="CASCADE"))
    itinerary_day_id: Mapped[int | None] = mapped_column(Integer)
    destination_id: Mapped[int] = mapped_column(ForeignKey("destinations.id", ondelete="RESTRICT"))
    priority: Mapped[StopPriority] = mapped_column(
        enum_type(StopPriority, name="priority", length=6)
    )
    status: Mapped[StopStatus] = mapped_column(enum_type(StopStatus, name="status", length=11))
    sequence_number: Mapped[int | None] = mapped_column(SmallInteger)
    arrival_time: Mapped[time | None] = mapped_column(Time)
    wait_minutes: Mapped[int | None] = mapped_column(SmallInteger)
    visit_start_time: Mapped[time | None] = mapped_column(Time)
    departure_time: Mapped[time | None] = mapped_column(Time)
    visit_minutes: Mapped[int | None] = mapped_column(SmallInteger)
    visit_minutes_override: Mapped[int | None] = mapped_column(SmallInteger)
    travel_minutes_from_previous: Mapped[int | None] = mapped_column(SmallInteger)
    drive_minutes_from_previous: Mapped[int | None] = mapped_column(SmallInteger)
    distance_meters_from_previous: Mapped[int | None] = mapped_column(Integer)
    travel_duration_source: Mapped[TravelDurationSource | None] = mapped_column(
        enum_type(TravelDurationSource, name="travel_duration_source", length=10)
    )
    unscheduled_reason: Mapped[str | None] = mapped_column(String(30))
    issues: Mapped[list[Any]] = mapped_column(JSON, default=list, server_default=text("'[]'"))

    itinerary: Mapped[Itinerary] = relationship(back_populates="stops")
    day: Mapped[ItineraryDay | None] = relationship(
        back_populates="stops", foreign_keys=[itinerary_day_id]
    )
    destination: Mapped[Destination] = relationship()
