"""Travel preference schemas (TECHNICAL_DESIGN §C5.5, §C5.6; FR-010, FR-011)."""

from typing import Annotated

from pydantic import BaseModel, ConfigDict, Field, StringConstraints

from app.db.models.enums import Pace

MAX_PREFERRED_CATEGORIES = 12
CATEGORY_CODE_MAX_LENGTH = 30  # categories.code is VARCHAR(30)

# Wall-clock time of day, "HH:MM" (24-hour, IST; ADR on time handling).
ClockTime = Annotated[str, StringConstraints(pattern=r"^(?:[01]\d|2[0-3]):[0-5]\d$")]
CategoryCode = Annotated[str, StringConstraints(min_length=1, max_length=CATEGORY_CODE_MAX_LENGTH)]


class PreferencesResponse(BaseModel):
    preferred_category_codes: list[str]
    pace: Pace
    default_day_start_time: str
    default_day_end_time: str
    questionnaire_completed: bool


class PreferencesUpdate(BaseModel):
    """Full replacement of the travel preferences (§C5.6)."""

    model_config = ConfigDict(extra="forbid")

    preferred_category_codes: Annotated[
        list[CategoryCode], Field(max_length=MAX_PREFERRED_CATEGORIES)
    ]
    pace: Pace
    default_day_start_time: ClockTime
    default_day_end_time: ClockTime
    mark_questionnaire_completed: bool | None = None
