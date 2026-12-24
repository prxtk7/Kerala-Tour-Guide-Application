"""Feasibility pre-check, per stop and without other stops (ITINERARY_ENGINE §5.4)."""

from __future__ import annotations

from collections.abc import Callable

from app.planner.model import UnscheduledReason
from app.planner.scheduler import _VERIFIED, Instance

# (day index, stop index) → can the stop be visited alone on that day as a round trip?
RoundTripCheck = Callable[[int, int], bool]


def round_trip_misfits(inst: Instance, round_trip_fits: RoundTripCheck) -> list[int]:
    """``BASE_CAMP`` stops whose start → stop → start round trip fits no available day."""
    days = inst.available_days
    if not inst.base_camp or not days:
        return []
    return [i for i in range(1, inst.n + 1) if not any(round_trip_fits(d, i) for d in days)]


def precheck(
    inst: Instance, round_trip_fits: RoundTripCheck, *, exclude_too_far: bool = True
) -> dict[int, UnscheduledReason]:
    """Return the stops that can never be scheduled, by matrix index, with their reason.

    Only days still available are considered (day 1 of a trip starting today may have ended).
    With no available day nothing is decided here and every stop ends as INSUFFICIENT_TIME.

    ``regret2-lns-1.2``: a stop known to be closed on every available day is
    CLOSED_ON_ALL_TRIP_DAYS whatever its hours status, and the other rules consider only the
    days on which it is not known to be closed.

    ``exclude_too_far=False`` (regret2-lns-1.0, ITINERARY_ENGINE §7.7) skips rule 4: a failed
    round trip does not prove a stop unschedulable when a direct leg is missing or the matrix
    breaks the triangle inequality, because the stop may still be reached via another stop.
    """
    reasons: dict[int, UnscheduledReason] = {}
    days = inst.available_days
    if not days:
        return reasons
    longest_window = max(inst.day_end[d] - inst.day_start[d] for d in days)
    for i in range(1, inst.n + 1):
        visit = inst.visit[i]
        reason: UnscheduledReason | None = None
        # regret2-lns-1.2: days on which the stop is not known to be closed (all days for
        # earlier algorithms, whose ``inst.closed`` is empty).
        open_days = [d for d in days if inst.day_weekday[d] not in inst.closed[i]]
        if not open_days:
            reason = UnscheduledReason.CLOSED_ON_ALL_TRIP_DAYS
        elif inst.hours[i] == _VERIFIED:
            any_interval = False
            fits = False
            for d in open_days:
                intervals = inst.intervals[i][inst.day_weekday[d] - 1]
                any_interval = any_interval or bool(intervals)
                for open_min, close_min in intervals:
                    low = max(open_min, inst.day_start[d])
                    high = min(close_min, inst.day_end[d])
                    if high - low >= visit:
                        fits = True
            if not fits:
                reason = (
                    UnscheduledReason.VISIT_LONGER_THAN_OPENING
                    if any_interval
                    else UnscheduledReason.CLOSED_ON_ALL_TRIP_DAYS
                )
        if reason is None and visit > longest_window:
            reason = UnscheduledReason.VISIT_LONGER_THAN_DAY
        if reason is None and all(
            inst.travel[j][i] is None for j in range(inst.n + 1) if j != i
        ):
            reason = UnscheduledReason.UNREACHABLE
        if (
            reason is None
            and exclude_too_far
            and inst.base_camp
            and not any(round_trip_fits(d, i) for d in open_days)
        ):
            reason = UnscheduledReason.TOO_FAR_FOR_DAY
        if reason is not None:
            reasons[i] = reason
    return reasons
