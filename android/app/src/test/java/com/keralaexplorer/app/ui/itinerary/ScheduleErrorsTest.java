package com.keralaexplorer.app.ui.itinerary;

import static org.junit.Assert.assertEquals;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.result.AppError;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Schedule {@code VALIDATION_ERROR} details shown in the editor (FR-054). */
public class ScheduleErrorsTest {

    private static final List<Integer> DAYS = Arrays.asList(1, 2, 3);

    private static List<ScheduleErrors.Line> lines(AppError.FieldError... details) {
        return ScheduleErrors.lines(AppError.validation(422, Arrays.asList(details)), DAYS);
    }

    @Test
    public void timeWindow_namesTheDayFromItsIndex() {
        List<ScheduleErrors.Line> lines =
                lines(new AppError.FieldError("days.1.day_end_time", "INVALID_TIME_WINDOW"));

        assertEquals(Collections.singletonList(
                new ScheduleErrors.Line(R.string.edit_error_window_day, 2)), lines);
    }

    @Test
    public void pastMidnight_namesTheDay() {
        assertEquals(new ScheduleErrors.Line(R.string.edit_error_past_midnight, 3),
                lines(new AppError.FieldError("days.2.stop_ids", "DAY_PAST_MIDNIGHT")).get(0));
    }

    @Test
    public void staleLayoutCodes_sayTheItineraryChanged_once() {
        List<ScheduleErrors.Line> lines = lines(
                new AppError.FieldError("days", "DAY_SET_MISMATCH"),
                new AppError.FieldError(null, "STOP_SET_MISMATCH"),
                new AppError.FieldError("days.0.stop_ids", "UNKNOWN_STOP"));

        assertEquals(Collections.singletonList(
                new ScheduleErrors.Line(R.string.edit_error_out_of_date, 0)), lines);
    }

    @Test
    public void noStopsRemain() {
        assertEquals(new ScheduleErrors.Line(R.string.edit_cannot_remove_last, 0),
                lines(new AppError.FieldError("removed_stop_ids", "NO_STOPS_REMAIN")).get(0));
    }

    @Test
    public void unknownCodeOrNoDetails_isTheGeneralMessage() {
        assertEquals(new ScheduleErrors.Line(R.string.error_validation, 0),
                lines(new AppError.FieldError("x", "SOMETHING_NEW")).get(0));
        assertEquals(new ScheduleErrors.Line(R.string.error_validation, 0), lines().get(0));
    }

    @Test
    public void indexOutsideTheDays_doesNotNameADay() {
        assertEquals(new ScheduleErrors.Line(R.string.edit_error_window, 0),
                lines(new AppError.FieldError("days.9.day_end_time", "INVALID_TIME_WINDOW"))
                        .get(0));
    }
}
