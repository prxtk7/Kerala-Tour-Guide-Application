"""Users service: travel preferences (TECHNICAL_DESIGN §A3 users module, §C5.5, §C5.6).

Preferences are columns on ``users`` plus the ``user_preferred_categories`` link table
(§B4.1, §B4.3). Codes are the public category identifiers; internal IDs are never exposed.
"""

from datetime import time

from fastapi import status
from sqlalchemy import select
from sqlalchemy.orm import Session

from app.core.errors import ApiError
from app.db.models import Category, User
from app.db.types import utc_now
from app.schemas.users import PreferencesResponse, PreferencesUpdate

# Daily window bounds shared with itinerary requests (§C9.1: window 120–960 minutes).
MIN_WINDOW_MINUTES = 120
MAX_WINDOW_MINUTES = 960


def _clock(value: time) -> str:
    return f"{value.hour:02d}:{value.minute:02d}"


def _parse_clock(value: str) -> time:
    hours, minutes = value.split(":")
    return time(int(hours), int(minutes))


def _minutes(value: time) -> int:
    return value.hour * 60 + value.minute


def _validation_error(field: str, code: str, message: str) -> ApiError:
    return ApiError(
        status.HTTP_422_UNPROCESSABLE_CONTENT,
        "VALIDATION_ERROR",
        "One or more fields are invalid.",
        details=[{"field": field, "code": code, "message": message}],
    )


def preferences_response(user: User) -> PreferencesResponse:
    """Preferred categories in category display order (the relationship's order)."""
    return PreferencesResponse(
        preferred_category_codes=[category.code for category in user.preferred_categories],
        pace=user.pace,
        default_day_start_time=_clock(user.default_day_start_time),
        default_day_end_time=_clock(user.default_day_end_time),
        questionnaire_completed=user.questionnaire_completed_at is not None,
    )


def replace_preferences(session: Session, user: User, update: PreferencesUpdate) -> PreferencesResponse:
    """Replace every preference field and commit.

    Repeated codes are ignored (as in the catalogue filters, §C7.2); every remaining code
    must name an existing category (``UNKNOWN_CATEGORY``). The daily window must be
    120–960 minutes with the start before the end (``INVALID_TIME_WINDOW``).
    ``mark_questionnaire_completed`` sets the completion time once; it is never cleared.
    """
    start = _parse_clock(update.default_day_start_time)
    end = _parse_clock(update.default_day_end_time)
    window = _minutes(end) - _minutes(start)
    if not MIN_WINDOW_MINUTES <= window <= MAX_WINDOW_MINUTES:
        raise _validation_error(
            "default_day_end_time",
            "INVALID_TIME_WINDOW",
            "The daily window must be 2 to 16 hours, with the start before the end.",
        )

    codes = list(dict.fromkeys(update.preferred_category_codes))
    categories: list[Category] = []
    if codes:
        found = {
            category.code: category
            for category in session.scalars(select(Category).where(Category.code.in_(codes)))
        }
        if len(found) != len(codes):
            raise _validation_error(
                "preferred_category_codes", "UNKNOWN_CATEGORY", "Unknown category code."
            )
        categories = sorted(found.values(), key=lambda c: (c.display_order, c.code))

    user.preferred_categories = categories
    user.pace = update.pace
    user.default_day_start_time = start
    user.default_day_end_time = end
    if update.mark_questionnaire_completed and user.questionnaire_completed_at is None:
        user.questionnaire_completed_at = utc_now()
    session.commit()
    session.refresh(user)
    return preferences_response(user)
