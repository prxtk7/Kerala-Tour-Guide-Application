"""Accounts: ``users``, ``refresh_tokens``, ``user_preferred_categories`` (TECHNICAL_DESIGN §B4.1–B4.3)."""

from __future__ import annotations

from datetime import datetime, time
from typing import TYPE_CHECKING

from sqlalchemy import (
    CHAR,
    CheckConstraint,
    Column,
    ForeignKey,
    Index,
    Integer,
    String,
    Table,
    text,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship
from sqlalchemy.types import Time

from app.db.base import Base
from app.db.models.enums import Pace
from app.db.types import UTCDateTime, enum_type, utc_now

if TYPE_CHECKING:
    from app.db.models.catalogue import Category
    from app.db.models.itinerary import Itinerary

# SQLAlchemy's SQLite TIME storage format is HH:MM:SS.ffffff; server defaults use the
# same format so string comparisons in CHECK constraints stay consistent.
DEFAULT_DAY_START = "09:00:00.000000"
DEFAULT_DAY_END = "18:00:00.000000"

user_preferred_categories = Table(
    "user_preferred_categories",
    Base.metadata,
    Column("user_id", ForeignKey("users.id", ondelete="CASCADE"), primary_key=True),
    Column("category_id", ForeignKey("categories.id", ondelete="RESTRICT"), primary_key=True),
)


class User(Base):
    __tablename__ = "users"
    __table_args__ = (
        CheckConstraint("email = lower(email)", name="email_lower_case"),
        CheckConstraint("token_version >= 0", name="token_version_non_negative"),
        CheckConstraint(
            "default_day_start_time < default_day_end_time", name="default_day_window_order"
        ),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    email: Mapped[str] = mapped_column(String(254), unique=True)
    password_hash: Mapped[str] = mapped_column(String(255))
    display_name: Mapped[str] = mapped_column(String(60))
    token_version: Mapped[int] = mapped_column(Integer, default=0, server_default=text("0"))
    pace: Mapped[Pace] = mapped_column(
        enum_type(Pace, name="pace", length=10),
        default=Pace.MODERATE,
        server_default=Pace.MODERATE.value,
    )
    default_day_start_time: Mapped[time] = mapped_column(
        Time, default=time(9, 0), server_default=DEFAULT_DAY_START
    )
    default_day_end_time: Mapped[time] = mapped_column(
        Time, default=time(18, 0), server_default=DEFAULT_DAY_END
    )
    questionnaire_completed_at: Mapped[datetime | None] = mapped_column(UTCDateTime)
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utc_now)
    updated_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utc_now, onupdate=utc_now)

    refresh_tokens: Mapped[list[RefreshToken]] = relationship(
        back_populates="user", cascade="all, delete-orphan", passive_deletes=True
    )
    preferred_categories: Mapped[list[Category]] = relationship(
        secondary=user_preferred_categories, order_by="Category.display_order"
    )
    itineraries: Mapped[list[Itinerary]] = relationship(
        back_populates="user", cascade="all, delete-orphan", passive_deletes=True
    )


class RefreshToken(Base):
    __tablename__ = "refresh_tokens"
    __table_args__ = (
        CheckConstraint("expires_at > created_at", name="expiry_after_creation"),
        Index(None, "family_id"),
        Index(None, "user_id"),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"))
    token_hash: Mapped[str] = mapped_column(CHAR(64), unique=True)
    family_id: Mapped[str] = mapped_column(String(36))
    created_at: Mapped[datetime] = mapped_column(UTCDateTime, default=utc_now)
    expires_at: Mapped[datetime] = mapped_column(UTCDateTime)
    revoked_at: Mapped[datetime | None] = mapped_column(UTCDateTime)

    user: Mapped[User] = relationship(back_populates="refresh_tokens")
