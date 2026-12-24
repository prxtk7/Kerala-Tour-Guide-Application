"""Portable column types shared by the ORM models."""

from datetime import UTC, datetime
from enum import StrEnum

from sqlalchemy import DateTime, Dialect, Enum
from sqlalchemy.types import TypeDecorator


def utc_now() -> datetime:
    """Current time as a timezone-aware UTC datetime."""
    return datetime.now(UTC)


class UTCDateTime(TypeDecorator[datetime]):
    """Timestamp stored in UTC and always returned timezone-aware (TECHNICAL_DESIGN §B1).

    SQLite has no timezone-aware type, so values are stored there as naive UTC; on
    PostgreSQL the column is ``TIMESTAMP WITH TIME ZONE``. Naive datetimes are
    rejected on write so local times can never be stored by mistake.
    """

    impl = DateTime(timezone=True)
    cache_ok = True

    def process_bind_param(self, value: datetime | None, dialect: Dialect) -> datetime | None:
        if value is None:
            return None
        if value.tzinfo is None or value.utcoffset() is None:
            raise ValueError("UTCDateTime requires a timezone-aware datetime")
        value = value.astimezone(UTC)
        return value.replace(tzinfo=None) if dialect.name == "sqlite" else value

    def process_result_value(self, value: datetime | None, dialect: Dialect) -> datetime | None:
        if value is None:
            return None
        if value.tzinfo is None:
            return value.replace(tzinfo=UTC)
        return value.astimezone(UTC)


def enum_type[E: StrEnum](enum_cls: type[E], *, name: str, length: int) -> Enum:
    """``VARCHAR(length)`` plus a named ``CHECK`` constraint listing the enum values.

    Non-native enums behave identically on SQLite and PostgreSQL and are extended by
    migration (TECHNICAL_DESIGN §B1, principle 2). Values, not member names, are stored.
    """
    return Enum(
        enum_cls,
        name=name,
        native_enum=False,
        create_constraint=True,
        length=length,
        values_callable=lambda members: [member.value for member in members],
        validate_strings=True,
    )
