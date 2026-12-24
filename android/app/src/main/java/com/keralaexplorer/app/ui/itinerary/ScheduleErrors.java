package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.result.AppError;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a {@code PUT /schedule} {@code VALIDATION_ERROR} (TECHNICAL_DESIGN §C9.6) into messages.
 * Day-specific details carry the index of the submitted day, which the draft sends in day order.
 */
public final class ScheduleErrors {

    /** One message; {@link #dayNumber} is 0 when it is not about one day. */
    public static final class Line {
        @StringRes
        public final int textRes;
        public final int dayNumber;

        Line(@StringRes int textRes, int dayNumber) {
            this.textRes = textRes;
            this.dayNumber = dayNumber;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Line && ((Line) o).textRes == textRes
                    && ((Line) o).dayNumber == dayNumber;
        }

        @Override
        public int hashCode() {
            return textRes * 31 + dayNumber;
        }
    }

    private static final Pattern DAY_INDEX = Pattern.compile("^days\\.(\\d+)\\.");

    private ScheduleErrors() {
    }

    /** Distinct messages in detail order; never empty for a validation error. */
    @NonNull
    public static List<Line> lines(@NonNull AppError error, @NonNull List<Integer> dayNumbers) {
        List<Line> lines = new ArrayList<>();
        for (AppError.FieldError detail : error.getFieldErrors()) {
            Line line = line(detail.getField(), detail.getCode(), dayNumbers);
            if (!lines.contains(line)) {
                lines.add(line);
            }
        }
        if (lines.isEmpty()) {
            lines.add(new Line(R.string.error_validation, 0));
        }
        return lines;
    }

    @NonNull
    static Line line(@Nullable String field, @NonNull String code,
                     @NonNull List<Integer> dayNumbers) {
        int day = dayNumber(field, dayNumbers);
        switch (code) {
            case "INVALID_TIME_WINDOW":
                return day > 0 ? new Line(R.string.edit_error_window_day, day)
                        : new Line(R.string.edit_error_window, 0);
            case "DAY_PAST_MIDNIGHT":
                return new Line(R.string.edit_error_past_midnight, Math.max(day, 0));
            case "NO_STOPS_REMAIN":
                return new Line(R.string.edit_cannot_remove_last, 0);
            case "DAY_SET_MISMATCH":
            case "STOP_SET_MISMATCH":
            case "UNKNOWN_STOP":
            case "INVALID_OVERRIDE":
                return new Line(R.string.edit_error_out_of_date, 0);
            default:
                return new Line(R.string.error_validation, 0);
        }
    }

    private static int dayNumber(@Nullable String field, @NonNull List<Integer> dayNumbers) {
        if (field == null) {
            return 0;
        }
        Matcher matcher = DAY_INDEX.matcher(field);
        if (!matcher.find()) {
            return 0;
        }
        try {
            int index = Integer.parseInt(matcher.group(1));
            return index >= 0 && index < dayNumbers.size() ? dayNumbers.get(index) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
