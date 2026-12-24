package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.DestinationSummaryResponse;
import com.keralaexplorer.app.data.model.ItineraryResponse;

/**
 * Maps the itinerary's machine-readable codes to the app's own string resources (NFR-020): the
 * server's English messages are never shown. Severity and feasibility always come with a text
 * label and an icon, never colour alone (NFR-011).
 */
public final class ItineraryLabels {

    /** How a stop's visit length is described (see {@link #visitMode}). */
    public enum VisitMode {
        /** The user set the length: shown as theirs, not as an estimate. */
        USER_SET,
        /** The plan's estimate, equal to the destination's listed estimate. */
        PLANNED,
        /**
         * The plan's estimate differs from the destination's listed estimate (pace adjustment or
         * the planner's 600-minute limit): both are shown, and the planned value is never called
         * the destination's curated duration.
         */
        PLANNED_DIFFERS_FROM_LISTED
    }

    private ItineraryLabels() {
    }

    @StringRes
    public static int issueMessage(@NonNull String code) {
        switch (code) {
            case "VISIT_DURATION_DEFAULTED":
                return R.string.issue_visit_duration_defaulted;
            case "VISIT_DURATION_CAPPED":
                return R.string.issue_visit_duration_capped;
            case "WAITED_FOR_OPENING":
                return R.string.issue_waited_for_opening;
            case "DAY_ALREADY_ENDED":
                return R.string.issue_day_already_ended;
            case "HOURS_UNVERIFIED":
                return R.string.issue_hours_unverified;
            case "HOURS_UNKNOWN":
                return R.string.issue_hours_unknown;
            case "OUTSIDE_LISTED_HOURS":
                return R.string.issue_outside_listed_hours;
            case "TRAVEL_TIME_ESTIMATED":
                return R.string.issue_travel_time_estimated;
            case "DESTINATION_INACTIVE":
                return R.string.issue_destination_inactive;
            case "CLOSED_ON_DAY":
                return R.string.issue_closed_on_day;
            case "CLOSES_BEFORE_VISIT_ENDS":
                return R.string.issue_closes_before_visit_ends;
            case "WAIT_TOO_LONG":
                return R.string.issue_wait_too_long;
            case "NO_ROUTE":
                return R.string.issue_no_route;
            case "DAY_WINDOW_EXCEEDED":
                return R.string.issue_day_window_exceeded;
            default:
                return R.string.issue_other;
        }
    }

    @StringRes
    public static int severityLabel(@NonNull String severity) {
        switch (severity) {
            case ItineraryResponse.SEVERITY_VIOLATION:
                return R.string.severity_violation;
            case ItineraryResponse.SEVERITY_WARNING:
                return R.string.severity_warning;
            case ItineraryResponse.SEVERITY_INFO:
            default:
                return R.string.severity_info;
        }
    }

    @DrawableRes
    public static int severityIcon(@NonNull String severity) {
        switch (severity) {
            case ItineraryResponse.SEVERITY_VIOLATION:
                return R.drawable.ic_error;
            case ItineraryResponse.SEVERITY_WARNING:
                return R.drawable.ic_warning;
            case ItineraryResponse.SEVERITY_INFO:
            default:
                return R.drawable.ic_info;
        }
    }

    /**
     * Whether an issue is shown on the stop. {@code TRAVEL_TIME_ESTIMATED} is on every leg until
     * Phase 6; the "Est." badge and the screen banner say it once instead of on every stop.
     */
    public static boolean isShownOnStop(@NonNull String code) {
        return !"TRAVEL_TIME_ESTIMATED".equals(code);
    }

    /** Unscheduled reason (FR-053); {@code null} means the user moved the stop out. */
    @StringRes
    public static int reason(@Nullable String reason) {
        if (reason == null) {
            return R.string.reason_user;
        }
        switch (reason) {
            case "CLOSED_ON_ALL_TRIP_DAYS":
                return R.string.reason_closed_on_all_trip_days;
            case "VISIT_LONGER_THAN_OPENING":
                return R.string.reason_visit_longer_than_opening;
            case "VISIT_LONGER_THAN_DAY":
                return R.string.reason_visit_longer_than_day;
            case "UNREACHABLE":
                return R.string.reason_unreachable;
            case "TOO_FAR_FOR_DAY":
                return R.string.reason_too_far_for_day;
            case "INSUFFICIENT_TIME":
                return R.string.reason_insufficient_time;
            default:
                return R.string.reason_other;
        }
    }

    @StringRes
    public static int feasibilityTitle(@Nullable String status) {
        if (status == null) {
            return R.string.feasibility_unknown;
        }
        switch (status) {
            case ItineraryResponse.FEASIBLE:
                return R.string.feasibility_feasible;
            case ItineraryResponse.FEASIBLE_WITH_WARNINGS:
                return R.string.feasibility_warnings;
            case ItineraryResponse.INFEASIBLE:
                return R.string.feasibility_infeasible;
            default:
                return R.string.feasibility_unknown;
        }
    }

    /** Longer explanation, or {@code 0} for an unknown status. */
    @StringRes
    public static int feasibilityMessage(@Nullable String status) {
        if (status == null) {
            return 0;
        }
        switch (status) {
            case ItineraryResponse.FEASIBLE:
                return R.string.feasibility_feasible_message;
            case ItineraryResponse.FEASIBLE_WITH_WARNINGS:
                return R.string.feasibility_warnings_message;
            case ItineraryResponse.INFEASIBLE:
                return R.string.feasibility_infeasible_message;
            default:
                return 0;
        }
    }

    @DrawableRes
    public static int feasibilityIcon(@Nullable String status) {
        if (ItineraryResponse.FEASIBLE.equals(status)) {
            return R.drawable.ic_check_circle;
        }
        if (ItineraryResponse.INFEASIBLE.equals(status)) {
            return R.drawable.ic_error;
        }
        return R.drawable.ic_warning;
    }

    @StringRes
    public static int tripStyle(@Nullable String style) {
        return ItineraryResponse.STYLE_TOURING.equals(style)
                ? R.string.itinerary_style_touring : R.string.itinerary_style_base_camp;
    }

    @StringRes
    public static int pace(@Nullable String pace) {
        if ("RELAXED".equals(pace)) {
            return R.string.itinerary_pace_relaxed;
        }
        if ("PACKED".equals(pace)) {
            return R.string.itinerary_pace_packed;
        }
        return R.string.itinerary_pace_moderate;
    }

    /** Opening-hours status of a stop's destination (FR-025): always stated. */
    @StringRes
    public static int hoursStatus(@Nullable String status) {
        if (status == null) {
            return R.string.hours_unknown;
        }
        switch (status) {
            case DestinationSummaryResponse.HOURS_VERIFIED:
                return R.string.hours_verified;
            case DestinationSummaryResponse.HOURS_UNVERIFIED:
                return R.string.hours_not_verified;
            case DestinationSummaryResponse.HOURS_ALWAYS_OPEN:
                return R.string.hours_always_open;
            case DestinationSummaryResponse.HOURS_UNKNOWN:
            default:
                return R.string.hours_unknown;
        }
    }

    /**
     * How to describe a stop's visit length. The API returns the planned length
     * ({@code visit_minutes}, which may be pace-adjusted or limited to 600 minutes) and the
     * destination's listed estimate ({@code destination.visit_minutes}); it has no flag saying
     * which adjustment applied, so the app shows both values when they differ instead of
     * guessing the cause.
     */
    @NonNull
    public static VisitMode visitMode(@NonNull ItineraryResponse.Stop stop) {
        if (stop.getVisitMinutesOverride() != null) {
            return VisitMode.USER_SET;
        }
        DestinationSummaryResponse destination = stop.getDestination();
        Integer listed = destination == null ? null : destination.getVisitMinutes();
        if (listed != null && listed != stop.getVisitMinutes()) {
            return VisitMode.PLANNED_DIFFERS_FROM_LISTED;
        }
        return VisitMode.PLANNED;
    }

    @StringRes
    public static int visitBasis(@Nullable String basis) {
        return DestinationSummaryResponse.BASIS_CURATED.equals(basis)
                ? R.string.itinerary_visit_basis_curated : R.string.itinerary_visit_basis_default;
    }

    /** {@code [hours, minutes]} of a non-negative duration. */
    @NonNull
    public static int[] hoursAndMinutes(int minutes) {
        int value = Math.max(0, minutes);
        return new int[] {value / 60, value % 60};
    }
}
