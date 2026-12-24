package com.keralaexplorer.app.ui.catalogue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.model.DestinationDetailResponse;
import com.keralaexplorer.app.data.model.DestinationSummaryResponse;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * Turns destination fields into display facts without guessing (FR-023, FR-025, AC-012): unknown
 * or unverified information stays explicitly unknown or unverified.
 */
public final class DestinationFacts {

    /** How opening hours are presented. */
    public enum HoursMode {
        /** Verified weekly schedule; days without periods are closed. */
        VERIFIED,
        /** Provisional periods; a day without periods is not known to be closed. */
        UNVERIFIED,
        /** Nothing known: no schedule, no closures. */
        UNKNOWN,
        /** No fixed restriction. */
        ALWAYS_OPEN
    }

    /** One weekday's line in the schedule. */
    public static final class DayHours {
        /** ISO weekday, 1 = Monday. */
        public final int dayOfWeek;
        /** {@code "09:00–13:00"} entries in order; empty when none listed. */
        @NonNull
        public final List<String> periods;
        /** True only when the schedule is verified and the day is a verified closed day. */
        public final boolean closed;
        /**
         * True when a cited source says the destination is closed on this weekday (planner 1.2).
         * Independent of the hours status: it never makes an unverified schedule verified.
         */
        public final boolean knownClosed;

        DayHours(int dayOfWeek, @NonNull List<String> periods, boolean closed,
                boolean knownClosed) {
            this.dayOfWeek = dayOfWeek;
            this.periods = Collections.unmodifiableList(periods);
            this.closed = closed;
            this.knownClosed = knownClosed;
        }
    }

    /** How the entry fee is presented. */
    public enum FeeMode {
        FREE,
        PAID,
        VARIES,
        UNKNOWN
    }

    private DestinationFacts() {
    }

    @NonNull
    public static HoursMode hoursMode(@Nullable String status) {
        if (DestinationSummaryResponse.HOURS_VERIFIED.equals(status)) {
            return HoursMode.VERIFIED;
        }
        if (DestinationSummaryResponse.HOURS_UNVERIFIED.equals(status)) {
            return HoursMode.UNVERIFIED;
        }
        if (DestinationSummaryResponse.HOURS_ALWAYS_OPEN.equals(status)) {
            return HoursMode.ALWAYS_OPEN;
        }
        return HoursMode.UNKNOWN;
    }

    /**
     * Seven lines (Monday first) for {@link HoursMode#VERIFIED} and {@link HoursMode#UNVERIFIED};
     * empty for the other modes. A day is marked closed only when the server lists it in
     * {@code closed_days_of_week}; it is marked known-closed only when the server lists it in
     * {@code known_closed_days_of_week}.
     */
    @NonNull
    public static List<DayHours> weeklyHours(@NonNull DestinationDetailResponse detail) {
        HoursMode mode = hoursMode(detail.getOpeningHoursStatus());
        if (mode != HoursMode.VERIFIED && mode != HoursMode.UNVERIFIED) {
            return Collections.emptyList();
        }
        List<Integer> closedDays = mode == HoursMode.VERIFIED ? detail.getClosedDaysOfWeek() : null;
        List<DayHours> week = new ArrayList<>(7);
        for (int day = 1; day <= 7; day++) {
            List<String> periods = new ArrayList<>();
            for (DestinationDetailResponse.OpeningPeriod period : detail.getOpeningHours()) {
                if (period != null && period.getDayOfWeek() == day
                        && period.getOpenTime() != null && period.getCloseTime() != null) {
                    periods.add(period.getOpenTime() + "–" + period.getCloseTime());
                }
            }
            boolean closed = periods.isEmpty() && closedDays != null && closedDays.contains(day);
            boolean knownClosed = periods.isEmpty()
                    && detail.getKnownClosedDaysOfWeek().contains(day);
            week.add(new DayHours(day, periods, closed, knownClosed));
        }
        return week;
    }

    /**
     * Known weekly closures (ISO weekdays 1–7, sorted, without duplicates) for every hours mode
     * except {@link HoursMode#ALWAYS_OPEN}, which cannot have one; empty when none are listed.
     */
    @NonNull
    public static List<Integer> knownClosedDays(@NonNull DestinationDetailResponse detail) {
        if (hoursMode(detail.getOpeningHoursStatus()) == HoursMode.ALWAYS_OPEN) {
            return Collections.emptyList();
        }
        TreeSet<Integer> days = new TreeSet<>();
        for (Integer day : detail.getKnownClosedDaysOfWeek()) {
            if (day != null && day >= 1 && day <= 7) {
                days.add(day);
            }
        }
        return new ArrayList<>(days);
    }

    @NonNull
    public static FeeMode feeMode(@Nullable DestinationDetailResponse.EntryFee fee) {
        String status = fee == null ? null : fee.getStatus();
        if (DestinationDetailResponse.FEE_FREE.equals(status)) {
            return FeeMode.FREE;
        }
        if (DestinationDetailResponse.FEE_PAID.equals(status)) {
            return FeeMode.PAID;
        }
        if (DestinationDetailResponse.FEE_VARIES.equals(status)) {
            return FeeMode.VARIES;
        }
        return FeeMode.UNKNOWN;
    }

    /** {hours, minutes} of a visit length; {@code null} when unknown or not positive. */
    @Nullable
    public static int[] hoursAndMinutes(@Nullable Integer minutes) {
        if (minutes == null || minutes <= 0) {
            return null;
        }
        return new int[] {minutes / 60, minutes % 60};
    }

    /** True for {@code http(s)} links only; other schemes are not opened. */
    public static boolean isWebLink(@Nullable String url) {
        if (url == null) {
            return false;
        }
        String lower = url.trim().toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    /** Text or {@code null} when blank. */
    @Nullable
    public static String text(@Nullable String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }
}
