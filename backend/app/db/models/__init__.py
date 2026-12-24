"""Central model registry.

Importing this package registers all tables on ``Base.metadata``: the ten MVP tables
plus the operational ``rate_limit_counters`` table (TECHNICAL_DESIGN Part B) and the
planner 1.2 ``destination_known_closures`` table. Alembic
and tests import from here.
"""

from app.db.base import Base
from app.db.models.catalogue import (
    Category,
    Destination,
    DestinationKnownClosure,
    DestinationOpeningHours,
    destination_categories,
)
from app.db.models.itinerary import Itinerary, ItineraryDay, ItineraryStop
from app.db.models.rate_limit import RateLimitCounter
from app.db.models.user import RefreshToken, User, user_preferred_categories

__all__ = [
    "Base",
    "Category",
    "Destination",
    "DestinationKnownClosure",
    "DestinationOpeningHours",
    "Itinerary",
    "ItineraryDay",
    "ItineraryStop",
    "RateLimitCounter",
    "RefreshToken",
    "User",
    "destination_categories",
    "user_preferred_categories",
]
