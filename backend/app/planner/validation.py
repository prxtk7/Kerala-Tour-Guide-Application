"""Structural validation of a ``PlanRequest``.

The itinerary service rejects bad user input with specific 422 codes (AC-020) before the
planner runs. This check is the planner's own guard: a request that reaches it with broken
structure (unknown stop keys, duplicate destinations, a malformed matrix) is refused instead of
producing an itinerary from invalid data.
"""

from __future__ import annotations

from app.planner.model import (
    MAX_STOPS,
    MAX_TRIP_DAYS,
    MINUTES_PER_DAY,
    WEEKDAYS,
    HoursStatus,
    InvalidPlanRequest,
    LegSource,
    Pace,
    PlanRequest,
    Priority,
    TripStyle,
)


def _is_int(value: object) -> bool:
    return type(value) is int


def _check_enum(value: object, enum_type: type, label: str) -> None:
    try:
        enum_type(value)
    except ValueError:
        raise InvalidPlanRequest(f"{label}: unknown value {value!r}.") from None


def validate_request(request: PlanRequest, *, min_stops: int = 1) -> None:
    _check_enum(request.trip_style, TripStyle, "trip_style")
    if request.pace is not None:
        _check_enum(request.pace, Pace, "pace")

    days = request.days
    if not 1 <= len(days) <= MAX_TRIP_DAYS:
        raise InvalidPlanRequest(f"A trip has 1–{MAX_TRIP_DAYS} days.")
    for index, day in enumerate(days, start=1):
        if day.day_number != index:
            raise InvalidPlanRequest("Day numbers must be 1, 2, … in order.")
        if not _is_int(day.weekday) or not 1 <= day.weekday <= WEEKDAYS:
            raise InvalidPlanRequest(f"Day {index}: weekday must be 1–7.")
        if index > 1 and day.weekday != days[index - 2].weekday % WEEKDAYS + 1:
            raise InvalidPlanRequest(f"Day {index}: weekdays must follow consecutive dates.")
        if (
            not _is_int(day.start_min)
            or not _is_int(day.end_min)
            or not 0 <= day.start_min < day.end_min <= MINUTES_PER_DAY
        ):
            raise InvalidPlanRequest(f"Day {index}: invalid time window.")

    now = request.today_now_min
    if now is not None and (not _is_int(now) or not 0 <= now < MINUTES_PER_DAY):
        raise InvalidPlanRequest("today_now_min must be 0–1439.")

    stops = request.stops
    if not min_stops <= len(stops) <= MAX_STOPS:
        raise InvalidPlanRequest(f"A request has {min_stops}–{MAX_STOPS} destinations.")
    keys: dict[str, None] = {}
    destinations: dict[int, None] = {}
    for stop in stops:
        label = f"Stop {stop.stop_key!r}"
        if not isinstance(stop.stop_key, str) or not stop.stop_key:
            raise InvalidPlanRequest("Every stop needs a non-empty stop_key.")
        if stop.stop_key in keys:
            raise InvalidPlanRequest(f"{label}: duplicate stop_key.")
        keys[stop.stop_key] = None
        if not _is_int(stop.destination_id) or stop.destination_id < 1:
            raise InvalidPlanRequest(f"{label}: destination_id must be a positive integer.")
        if stop.destination_id in destinations:
            raise InvalidPlanRequest(f"{label}: duplicate destination_id.")
        destinations[stop.destination_id] = None
        _check_enum(stop.priority, Priority, f"{label} priority")
        _check_enum(stop.hours_status, HoursStatus, f"{label} hours_status")
        if not _is_int(stop.visit_min) or not 1 <= stop.visit_min <= MINUTES_PER_DAY:
            raise InvalidPlanRequest(f"{label}: visit_min must be 1–{MINUTES_PER_DAY}.")
        if not isinstance(stop.duration_defaulted, bool):
            raise InvalidPlanRequest(f"{label}: duration_defaulted must be a boolean.")
        _check_hours(stop.weekly_intervals, HoursStatus(stop.hours_status), label)
        _check_known_closures(
            stop.known_closed_weekdays, HoursStatus(stop.hours_status), stop.weekly_intervals, label
        )

    size = len(stops) + 1
    if len(request.matrix) != size or any(len(row) != size for row in request.matrix):
        raise InvalidPlanRequest(f"The matrix must be {size} × {size} (start + destinations).")
    for i, row in enumerate(request.matrix):
        for j, cell in enumerate(row):
            if i == j:
                continue
            _check_enum(cell.source, LegSource, f"Leg {i}→{j} source")
            if cell.exists:
                if not all(
                    _is_int(value) and value >= 0
                    for value in (cell.travel_min, cell.drive_min, cell.distance_m)
                ):
                    raise InvalidPlanRequest(f"Leg {i}→{j}: values must be non-negative integers.")
            elif cell.travel_min is not None:
                raise InvalidPlanRequest(f"Leg {i}→{j}: a leg without a route has no travel time.")


def _check_hours(weekly: object, status: HoursStatus, label: str) -> None:
    if not isinstance(weekly, tuple) or len(weekly) != WEEKDAYS:
        raise InvalidPlanRequest(f"{label}: weekly_intervals must have 7 weekdays.")
    has_rows = False
    for intervals in weekly:
        if not isinstance(intervals, tuple):
            raise InvalidPlanRequest(f"{label}: intervals must be tuples.")
        previous_close = -1
        for interval in intervals:
            if (
                not isinstance(interval, tuple)
                or len(interval) != 2
                or not all(_is_int(value) for value in interval)
            ):
                raise InvalidPlanRequest(f"{label}: an interval is (open_min, close_min).")
            open_min, close_min = interval
            if not 0 <= open_min < close_min <= MINUTES_PER_DAY or open_min < previous_close:
                raise InvalidPlanRequest(f"{label}: intervals must be valid, sorted and disjoint.")
            previous_close = close_min
            has_rows = True
    if has_rows and status in (HoursStatus.UNKNOWN, HoursStatus.ALWAYS_OPEN):
        raise InvalidPlanRequest(f"{label}: {status} hours have no opening intervals.")


def _check_known_closures(
    closed: object, status: HoursStatus, weekly: tuple[tuple[tuple[int, int], ...], ...], label: str
) -> None:
    """Known weekly closures (planner 1.2): ISO weekdays, never on a day with intervals, and
    never for hours that are open every day."""
    if not isinstance(closed, frozenset) or not all(
        _is_int(day) and 1 <= day <= WEEKDAYS for day in closed
    ):
        raise InvalidPlanRequest(
            f"{label}: known_closed_weekdays must be a frozenset of weekdays 1–7."
        )
    if closed and status is HoursStatus.ALWAYS_OPEN:
        raise InvalidPlanRequest(f"{label}: ALWAYS_OPEN hours have no known closures.")
    for day in closed:
        if weekly[day - 1]:
            raise InvalidPlanRequest(
                f"{label}: weekday {day} has opening intervals and a known closure."
            )
