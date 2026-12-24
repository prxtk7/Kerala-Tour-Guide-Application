"""Public catalogue response schemas (TECHNICAL_DESIGN §C6, §C7).

Built explicitly from query results, never from ORM objects: internal columns
(``name_key``, ``search_text``, timestamps, category IDs, ``image_ref``) never appear.
"""

from datetime import date
from typing import Literal

from pydantic import BaseModel


class DistrictOut(BaseModel):
    code: str
    name: str


class CategoryOut(BaseModel):
    code: str
    name: str
    default_visit_minutes: int
    display_order: int


class CodeName(BaseModel):
    code: str
    name: str


class DestinationSummary(BaseModel):
    id: int
    slug: str
    name: str
    short_description: str
    district: CodeName
    primary_category: CodeName
    category_codes: list[str]
    latitude: float
    longitude: float
    visit_minutes: int
    visit_duration_basis: Literal["CURATED", "CATEGORY_DEFAULT"]
    opening_hours_status: Literal["VERIFIED", "UNVERIFIED", "UNKNOWN", "ALWAYS_OPEN"]
    image_url: str | None
    image_alt_text: str | None
    is_active: bool


class DestinationPage(BaseModel):
    items: list[DestinationSummary]
    page: int
    page_size: int
    total_items: int
    total_pages: int


class OpeningPeriod(BaseModel):
    day_of_week: int
    open_time: str
    close_time: str


class EntryFee(BaseModel):
    status: Literal["FREE", "PAID", "VARIES", "UNKNOWN"]
    domestic_adult_inr: int | None
    foreign_adult_inr: int | None


class ImageOut(BaseModel):
    url: str
    alt_text: str | None
    attribution: str | None
    licence: str | None
    source_url: str | None


class SourceOut(BaseModel):
    name: str
    url: str | None
    retrieved_on: date | None


class DestinationDetail(DestinationSummary):
    description: str | None
    location_text: str | None
    categories: list[CodeName]
    opening_hours: list[OpeningPeriod]
    closed_days_of_week: list[int] | None
    # Planner 1.2: weekdays a cited source says the destination is closed, for every hours
    # status (empty when none are recorded). Separate from closed_days_of_week, which is
    # derived from VERIFIED schedules only, so unknown or unverified hours stay unknown.
    known_closed_days_of_week: list[int]
    opening_hours_warning: Literal["HOURS_UNVERIFIED", "HOURS_UNKNOWN"] | None
    entry_fee: EntryFee
    website_url: str | None
    notes: str | None
    image: ImageOut | None
    source: SourceOut
    last_verified_on: date | None
