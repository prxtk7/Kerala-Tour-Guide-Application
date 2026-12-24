"""Itinerary request and response schemas (TECHNICAL_DESIGN §C9; FR-050 – FR-064).

Requests reject unknown fields. Rules that have their own error codes (date range, trip
length, number and uniqueness of destinations, time windows, overrides, service area) are
checked by the itinerary service so that each failure reports its specific code (AC-020);
the schemas enforce only types and simple bounds.

Every leg carries ``travel_duration_source``. Until Phase 6 delivers road routing it is
always ``ESTIMATED``: a straight-line estimate, never a road-route duration.
"""

from datetime import date, datetime
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, StringConstraints

from app.db.models.enums import (
    FeasibilityStatus,
    Pace,
    StopPriority,
    TravelDurationSource,
    TripStyle,
)
from app.schemas.catalogue import DestinationSummary
from app.schemas.users import ClockTime

MAX_ID = 2_147_483_647

Title = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=100)]
Label = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=120)]
Id = Annotated[int, Field(ge=1, le=MAX_ID)]
VisitOverride = Annotated[int, Field(strict=True)]


# --------------------------------------------------------------------------- requests


class StartLocation(BaseModel):
    model_config = ConfigDict(extra="forbid")

    label: Label
    latitude: Annotated[float, Field(allow_inf_nan=False)]
    longitude: Annotated[float, Field(allow_inf_nan=False)]


class DayOverride(BaseModel):
    model_config = ConfigDict(extra="forbid")

    date: date
    day_start_time: ClockTime
    day_end_time: ClockTime


class RequestedDestination(BaseModel):
    model_config = ConfigDict(extra="forbid")

    destination_id: Id
    priority: StopPriority


class GenerateRequest(BaseModel):
    """``POST /itineraries/generate`` (§C9.2)."""

    model_config = ConfigDict(extra="forbid")

    title: Title
    start_date: date
    end_date: date
    default_day_start_time: ClockTime | None = None
    default_day_end_time: ClockTime | None = None
    day_overrides: list[DayOverride] = Field(default_factory=list)
    start_location: StartLocation
    trip_style: TripStyle
    pace: Pace | None = None
    # 1–20 (§C9.2): more than 20 is reported by the service as TOO_MANY_DESTINATIONS.
    destinations: Annotated[list[RequestedDestination], Field(min_length=1)]


class TitleUpdate(BaseModel):
    """``PATCH /itineraries/{id}`` (§C9.5)."""

    model_config = ConfigDict(extra="forbid")

    title: Title


class ScheduleDay(BaseModel):
    model_config = ConfigDict(extra="forbid")

    day_number: Annotated[int, Field(ge=1, le=MAX_ID)]
    day_start_time: ClockTime
    day_end_time: ClockTime
    stop_ids: list[Id]
    visit_minutes_overrides: dict[str, VisitOverride | None] = Field(default_factory=dict)


class ScheduleUpdate(BaseModel):
    """``PUT /itineraries/{id}/schedule`` (§C9.6)."""

    model_config = ConfigDict(extra="forbid")

    version: Annotated[int, Field(ge=1, le=MAX_ID)]
    days: list[ScheduleDay]
    unscheduled_stop_ids: list[Id] = Field(default_factory=list)
    removed_stop_ids: list[Id] = Field(default_factory=list)


# --------------------------------------------------------------------------- responses


class Issue(BaseModel):
    code: str
    severity: Literal["INFO", "WARNING", "VIOLATION"]
    message: str


class Point(BaseModel):
    label: str
    latitude: float
    longitude: float


class LegOut(BaseModel):
    """``travel_minutes`` is planned (buffered); ``drive_minutes`` is the raw estimate."""

    travel_minutes: int | None
    drive_minutes: int | None
    distance_meters: int | None
    travel_duration_source: TravelDurationSource | None


class StopOut(BaseModel):
    stop_id: int
    sequence_number: int
    destination: DestinationSummary
    priority: StopPriority
    leg: LegOut
    arrival_time: str
    wait_minutes: int
    visit_start_time: str
    departure_time: str
    visit_minutes: int
    visit_minutes_override: int | None
    issues: list[Issue]


class DayOut(BaseModel):
    day_number: int
    date: date
    day_start_time: str
    day_end_time: str
    start_point: Point
    departure_time: str | None
    finish_time: str | None
    return_leg: LegOut | None
    issues: list[Issue]
    stops: list[StopOut]


class UnscheduledOut(BaseModel):
    """``reason`` is the planner's reason, or ``null`` for a stop the user unscheduled."""

    stop_id: int
    destination: DestinationSummary
    priority: StopPriority
    reason: str | None


class Totals(BaseModel):
    travel_minutes: int
    distance_meters: int
    scheduled_stops: int
    unscheduled_stops: int
    estimated_legs: int


class ItineraryOut(BaseModel):
    """The itinerary object (§C9.1)."""

    id: int
    title: str
    start_date: date
    end_date: date
    start_location: Point
    trip_style: TripStyle
    pace: Pace
    feasibility_status: FeasibilityStatus
    plan_note: str
    algorithm_version: str
    version: int
    totals: Totals
    days: list[DayOut]
    unscheduled: list[UnscheduledOut]
    created_at: datetime
    updated_at: datetime


class ItinerarySummary(BaseModel):
    id: int
    title: str
    start_date: date
    end_date: date
    trip_style: TripStyle
    feasibility_status: FeasibilityStatus
    scheduled_stops: int
    unscheduled_stops: int
    updated_at: datetime


class ItineraryPage(BaseModel):
    items: list[ItinerarySummary]
    page: int
    page_size: int
    total_items: int
    total_pages: int
