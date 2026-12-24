package com.keralaexplorer.app.ui.catalogue;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.keralaexplorer.app.data.model.DestinationDetailResponse;

import org.junit.Test;

import java.util.List;

/** Unknown or unverified facts are never shown as known (FR-025, AC-012). Synthetic data. */
public class DestinationFactsTest {

    private static DestinationDetailResponse detail(String status, String hours, String closed) {
        return new Gson().fromJson("{\"id\":1,\"name\":\"Synthetic\",\"opening_hours_status\":\""
                + status + "\",\"opening_hours\":" + hours + ",\"closed_days_of_week\":" + closed
                + "}", DestinationDetailResponse.class);
    }

    @Test
    public void verifiedHours_listPeriods_andOnlyListedClosedDays() {
        List<DestinationFacts.DayHours> week = DestinationFacts.weeklyHours(detail("VERIFIED",
                "[{\"day_of_week\":2,\"open_time\":\"09:00\",\"close_time\":\"13:00\"},"
                        + "{\"day_of_week\":2,\"open_time\":\"14:00\",\"close_time\":\"17:00\"}]",
                "[1]"));

        assertEquals(7, week.size());
        assertTrue(week.get(0).closed);
        assertEquals(List.of("09:00–13:00", "14:00–17:00"), week.get(1).periods);
        assertFalse(week.get(1).closed);
        // Wednesday has no period but is not in closed_days_of_week: not reported as closed.
        assertFalse(week.get(2).closed);
    }

    @Test
    public void unverifiedHours_neverReportAClosedDay() {
        List<DestinationFacts.DayHours> week = DestinationFacts.weeklyHours(detail("UNVERIFIED",
                "[{\"day_of_week\":2,\"open_time\":\"10:00\",\"close_time\":\"16:00\"}]", "[1]"));

        assertEquals(DestinationFacts.HoursMode.UNVERIFIED, DestinationFacts.hoursMode("UNVERIFIED"));
        assertFalse(week.get(0).closed);
        assertTrue(week.get(0).periods.isEmpty());
    }

    @Test
    public void unknownAndAlwaysOpen_haveNoSchedule() {
        assertTrue(DestinationFacts.weeklyHours(detail("UNKNOWN", "[]", "null")).isEmpty());
        assertTrue(DestinationFacts.weeklyHours(detail("ALWAYS_OPEN", "[]", "null")).isEmpty());
        assertEquals(DestinationFacts.HoursMode.UNKNOWN, DestinationFacts.hoursMode(null));
        assertEquals(DestinationFacts.HoursMode.UNKNOWN, DestinationFacts.hoursMode("NEW_STATUS"));
    }

    private static DestinationDetailResponse withKnown(String status, String hours, String known) {
        return new Gson().fromJson("{\"id\":1,\"name\":\"Synthetic\",\"opening_hours_status\":\""
                + status + "\",\"opening_hours\":" + hours + ",\"closed_days_of_week\":null"
                + ",\"known_closed_days_of_week\":" + known + "}", DestinationDetailResponse.class);
    }

    @Test
    public void unverifiedHours_markOnlyKnownClosedDays_andNeverVerifiedClosed() {
        List<DestinationFacts.DayHours> week = DestinationFacts.weeklyHours(withKnown("UNVERIFIED",
                "[{\"day_of_week\":2,\"open_time\":\"09:00\",\"close_time\":\"13:00\"}]", "[1]"));

        assertTrue(week.get(0).knownClosed);
        assertFalse(week.get(0).closed);
        // Wednesday has no period and no known closure: still unknown.
        assertFalse(week.get(2).knownClosed);
        assertFalse(week.get(2).closed);
        assertFalse(week.get(1).knownClosed);
    }

    @Test
    public void knownClosedDays_areSortedValidAndIgnoredForAlwaysOpen() {
        assertEquals(List.of(1, 6), DestinationFacts.knownClosedDays(
                withKnown("UNKNOWN", "[]", "[6,1,1,0,8]")));
        assertTrue(DestinationFacts.knownClosedDays(withKnown("ALWAYS_OPEN", "[]", "[1]")).isEmpty());
        assertTrue(DestinationFacts.knownClosedDays(withKnown("UNVERIFIED", "[]", "[]")).isEmpty());
        // A server without the field: no closure, never an exception.
        assertTrue(DestinationFacts.knownClosedDays(detail("UNVERIFIED", "[]", "null")).isEmpty());
        assertTrue(detail("UNVERIFIED", "[]", "null").getKnownClosedDaysOfWeek().isEmpty());
    }

    @Test
    public void fees_mapStatus_andUnknownByDefault() {
        assertEquals(DestinationFacts.FeeMode.UNKNOWN, DestinationFacts.feeMode(null));
        assertEquals(DestinationFacts.FeeMode.FREE, DestinationFacts.feeMode(
                new DestinationDetailResponse.EntryFee("FREE", null, null)));
        assertEquals(DestinationFacts.FeeMode.PAID, DestinationFacts.feeMode(
                new DestinationDetailResponse.EntryFee("PAID", 50, null)));
        assertEquals(DestinationFacts.FeeMode.VARIES, DestinationFacts.feeMode(
                new DestinationDetailResponse.EntryFee("VARIES", null, null)));
        assertEquals(DestinationFacts.FeeMode.UNKNOWN, DestinationFacts.feeMode(
                new DestinationDetailResponse.EntryFee(null, null, null)));
    }

    @Test
    public void durations_andLinks_andBlankText() {
        assertArrayEquals(new int[] {1, 30}, DestinationFacts.hoursAndMinutes(90));
        assertArrayEquals(new int[] {0, 45}, DestinationFacts.hoursAndMinutes(45));
        assertNull(DestinationFacts.hoursAndMinutes(null));
        assertNull(DestinationFacts.hoursAndMinutes(0));
        assertTrue(DestinationFacts.isWebLink("https://example.org/a"));
        assertFalse(DestinationFacts.isWebLink("javascript:alert(1)"));
        assertFalse(DestinationFacts.isWebLink(null));
        assertNull(DestinationFacts.text("   "));
        assertEquals("x", DestinationFacts.text(" x "));
    }
}
