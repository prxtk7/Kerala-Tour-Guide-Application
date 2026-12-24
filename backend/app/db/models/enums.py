"""Enumerated column values (TECHNICAL_DESIGN Part B; API names in §C2.7)."""

from enum import StrEnum


class Pace(StrEnum):
    RELAXED = "RELAXED"
    MODERATE = "MODERATE"
    PACKED = "PACKED"


class OpeningHoursStatus(StrEnum):
    VERIFIED = "VERIFIED"
    UNVERIFIED = "UNVERIFIED"
    UNKNOWN = "UNKNOWN"
    ALWAYS_OPEN = "ALWAYS_OPEN"


class EntryFeeStatus(StrEnum):
    FREE = "FREE"
    PAID = "PAID"
    VARIES = "VARIES"
    UNKNOWN = "UNKNOWN"


class TripStyle(StrEnum):
    BASE_CAMP = "BASE_CAMP"
    TOURING = "TOURING"


class FeasibilityStatus(StrEnum):
    FEASIBLE = "FEASIBLE"
    FEASIBLE_WITH_WARNINGS = "FEASIBLE_WITH_WARNINGS"
    INFEASIBLE = "INFEASIBLE"


class StopPriority(StrEnum):
    HIGH = "HIGH"
    NORMAL = "NORMAL"


class StopStatus(StrEnum):
    SCHEDULED = "SCHEDULED"
    UNSCHEDULED = "UNSCHEDULED"


class TravelDurationSource(StrEnum):
    ROUTES_API = "ROUTES_API"
    ESTIMATED = "ESTIMATED"
