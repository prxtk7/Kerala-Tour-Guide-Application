package com.keralaexplorer.app.ui.itinerary;

import android.content.res.Resources;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.ui.preferences.PreferencesForm;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.util.Locale;

/**
 * Resource-backed text for itineraries. Times are the itinerary's IST wall-clock values
 * (NFR-020), formatted for the device's locale without any time-zone conversion.
 */
public final class ItineraryText {

    private static final int METERS_PER_KM = 1000;

    private ItineraryText() {
    }

    /** "1 h 30 min", "2 h" or "45 min". */
    @NonNull
    public static String duration(@NonNull Resources res, int minutes) {
        int[] hm = ItineraryLabels.hoursAndMinutes(minutes);
        if (hm[0] == 0) {
            return res.getString(R.string.duration_minutes, hm[1]);
        }
        return hm[1] == 0
                ? res.getString(R.string.duration_hours, hm[0])
                : res.getString(R.string.duration_hours_minutes, hm[0], hm[1]);
    }

    /** "12.4 km" or "850 m". */
    @NonNull
    public static String distance(@NonNull Resources res, int meters) {
        if (meters < METERS_PER_KM) {
            return res.getString(R.string.distance_m, Math.max(0, meters));
        }
        return res.getString(R.string.distance_km, meters / (double) METERS_PER_KM);
    }

    /** An {@code HH:MM} clock value in the locale's short time format; unparseable as given. */
    @NonNull
    public static String clock(@Nullable String value) {
        if (value == null) {
            return "";
        }
        try {
            return LocalTime.parse(value)
                    .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT));
        } catch (DateTimeParseException e) {
            return value;
        }
    }

    @NonNull
    public static String clock(int minutes) {
        return clock(PreferencesForm.formatClock(minutes));
    }

    /** "Mon, 11 Jan 2027"-style date with the weekday; unparseable as given. */
    @NonNull
    public static String date(@Nullable String value) {
        if (value == null) {
            return "";
        }
        try {
            return date(LocalDate.parse(value));
        } catch (DateTimeParseException e) {
            return value;
        }
    }

    @NonNull
    public static String date(@NonNull LocalDate date) {
        String weekday = date.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT,
                Locale.getDefault());
        return weekday + ", " + date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
    }

    /** Date without the weekday, for date ranges. */
    @NonNull
    public static String shortDate(@Nullable String value) {
        if (value == null) {
            return "";
        }
        try {
            return LocalDate.parse(value).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
        } catch (DateTimeParseException e) {
            return value;
        }
    }
}
