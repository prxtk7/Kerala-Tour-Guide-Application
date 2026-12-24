package com.keralaexplorer.app.ui.itinerary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.model.GenerateItineraryRequest;
import com.keralaexplorer.app.data.model.Preferences;

import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The itinerary request form (FR-050) and its checks, which mirror the M6 API's. */
public class ItineraryFormTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 5);

    private static ItineraryForm validForm() {
        ItineraryForm form = ItineraryForm.fromPreferences("Synthetic trip",
                new Preferences(Collections.emptyList(), "RELAXED", "08:30", "18:30", true), TODAY);
        form.setStartLabel("Synthetic base");
        form.setStartLocation(10.0, 76.3);
        Map<Long, String> names = new HashMap<>();
        names.put(1L, "Synthetic A");
        names.put(2L, "Synthetic B");
        form.setDestinations(Arrays.asList(1L, 2L), names);
        return form;
    }

    @Test
    public void fromPreferences_isATwoDayTripStartingTomorrow_withThePreferredPaceAndHours() {
        ItineraryForm form = validForm();

        assertEquals(TODAY.plusDays(1), form.getStartDate());
        assertEquals(TODAY.plusDays(2), form.getEndDate());
        assertEquals("RELAXED", form.getPace());
        assertEquals(8 * 60 + 30, form.getDayStartMinutes());
        assertEquals(18 * 60 + 30, form.getDayEndMinutes());
        assertTrue(form.problems(TODAY).isEmpty());
    }

    @Test
    public void fromPreferences_withMissingValues_usesTheDefaults() {
        ItineraryForm form = ItineraryForm.fromPreferences("t", new Preferences(), TODAY);

        assertEquals("MODERATE", form.getPace());
        assertEquals(9 * 60, form.getDayStartMinutes());
        assertEquals(18 * 60, form.getDayEndMinutes());
    }

    @Test
    public void toRequest_matchesTheApiContract() {
        ItineraryForm form = validForm();
        form.setHighPriority(2L, true);
        form.setTripStyle("TOURING");
        form.setOverride(TODAY.plusDays(1), 12 * 60, 18 * 60);

        GenerateItineraryRequest request = form.toRequest();

        assertEquals("Synthetic trip", request.getTitle());
        assertEquals("2027-01-06", request.getStartDate());
        assertEquals("2027-01-07", request.getEndDate());
        assertEquals(1, request.getDayOverrides().size());
        assertEquals("2027-01-06", request.getDayOverrides().get(0).getDate());
        assertEquals(2, request.getDestinations().size());
        assertEquals("NORMAL", request.getDestinations().get(0).getPriority());
        assertEquals("HIGH", request.getDestinations().get(1).getPriority());
    }

    @Test
    public void overrideEqualToTheUsualDay_isNotSent() {
        ItineraryForm form = validForm();
        form.setOverride(TODAY.plusDays(1), form.getDayStartMinutes(), form.getDayEndMinutes());

        assertTrue(form.toRequest().getDayOverrides().isEmpty());
    }

    @Test
    public void changingDates_dropsOverridesOutsideTheTrip() {
        ItineraryForm form = validForm();
        form.setOverride(TODAY.plusDays(2), 10 * 60, 16 * 60);

        form.setDates(TODAY.plusDays(1), TODAY.plusDays(1));

        assertNull(form.getOverride(TODAY.plusDays(2)));
        assertEquals(1, form.tripDates().size());
    }

    @Test
    public void dateChecks() {
        ItineraryForm form = validForm();
        form.setDates(TODAY.minusDays(1), TODAY);
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.START_IN_PAST));

        form.setDates(TODAY.plusDays(366), TODAY.plusDays(366));
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.START_TOO_FAR));

        form.setDates(TODAY.plusDays(3), TODAY.plusDays(2));
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.END_BEFORE_START));

        form.setDates(TODAY.plusDays(1), TODAY.plusDays(15));
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.TRIP_TOO_LONG));

        form.setDates(TODAY.plusDays(1), TODAY.plusDays(14));
        assertTrue(form.problems(TODAY).isEmpty());
    }

    @Test
    public void windowChecks_coverTheUsualDayAndEachOverride() {
        ItineraryForm form = validForm();
        form.setDayEndMinutes(form.getDayStartMinutes() + 60);
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.DAY_WINDOW_INVALID));

        form = validForm();
        form.setOverride(TODAY.plusDays(1), 18 * 60, 9 * 60);
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.OVERRIDE_WINDOW_INVALID));
        form.clearOverride(TODAY.plusDays(1));
        assertTrue(form.problems(TODAY).isEmpty());
    }

    @Test
    public void startChecks() {
        ItineraryForm form = ItineraryForm.fromPreferences("t", new Preferences(), TODAY);
        form.setDestinations(Collections.singletonList(1L),
                Collections.singletonMap(1L, "Synthetic A"));
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.START_LOCATION_MISSING));
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.START_LABEL_MISSING));

        form.setStartLocation(28.6, 77.2); // outside Kerala
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.OUTSIDE_SERVICE_AREA));

        form.setStartLabel(repeat('x', 121));
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.START_LABEL_TOO_LONG));
    }

    @Test
    public void titleChecks() {
        ItineraryForm form = validForm();
        form.setTitle("   ");
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.TITLE_MISSING));
        form.setTitle(repeat('x', 101));
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.TITLE_TOO_LONG));
    }

    @Test
    public void destinations_noLongerListedAreLeftOut_andPriorityIsKept() {
        ItineraryForm form = validForm();
        form.setHighPriority(1L, true);

        form.setDestinations(Arrays.asList(1L, 3L), Collections.singletonMap(1L, "Synthetic A"));

        assertEquals(1, form.getDestinations().size());
        assertTrue(form.getDestinations().get(0).high);
    }

    @Test
    public void destinationCountChecks() {
        ItineraryForm form = validForm();
        form.setDestinations(Collections.emptyList(), Collections.emptyMap());
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.NO_DESTINATIONS));

        List<Long> ids = new ArrayList<>();
        Map<Long, String> names = new HashMap<>();
        for (long id = 1; id <= 21; id++) {
            ids.add(id);
            names.put(id, "Synthetic " + id);
        }
        form.setDestinations(ids, names);
        assertTrue(form.problems(TODAY).contains(ItineraryForm.Problem.TOO_MANY_DESTINATIONS));
    }

    @Test
    public void serviceArea_matchesTheApiBounds() {
        assertTrue(ItineraryForm.isInServiceArea(8.0, 74.5));
        assertTrue(ItineraryForm.isInServiceArea(13.0, 77.6));
        assertFalse(ItineraryForm.isInServiceArea(7.99, 76.0));
        assertFalse(ItineraryForm.isInServiceArea(10.0, 77.61));
    }

    @Test
    public void serverCodes_mapToFormProblems() {
        assertEquals(ItineraryForm.Problem.START_IN_PAST,
                ItineraryForm.problemForServerCode("start_date", "START_DATE_IN_PAST"));
        assertEquals(ItineraryForm.Problem.DAY_WINDOW_INVALID,
                ItineraryForm.problemForServerCode("default_day_end_time", "INVALID_TIME_WINDOW"));
        assertEquals(ItineraryForm.Problem.OVERRIDE_WINDOW_INVALID,
                ItineraryForm.problemForServerCode("day_overrides.0.day_end_time",
                        "INVALID_TIME_WINDOW"));
        assertEquals(ItineraryForm.Problem.OVERRIDE_WINDOW_INVALID,
                ItineraryForm.problemForServerCode("day_overrides.0.date",
                        "OVERRIDE_OUTSIDE_RANGE"));
        assertEquals(ItineraryForm.Problem.OUTSIDE_SERVICE_AREA,
                ItineraryForm.problemForServerCode("start_location", "OUTSIDE_SERVICE_AREA"));
        assertEquals(ItineraryForm.Problem.DESTINATION_UNAVAILABLE,
                ItineraryForm.problemForServerCode("destinations.0.destination_id",
                        "DESTINATION_INACTIVE"));
        assertEquals(ItineraryForm.Problem.NO_DESTINATIONS,
                ItineraryForm.problemForServerCode("destinations", "TOO_SHORT"));
        assertEquals(ItineraryForm.Problem.TITLE_MISSING,
                ItineraryForm.problemForServerCode("title", "STRING_TOO_SHORT"));
        assertNull(ItineraryForm.problemForServerCode(null, "SOMETHING_NEW"));
    }

    private static String repeat(char c, int n) {
        char[] chars = new char[n];
        Arrays.fill(chars, c);
        return new String(chars);
    }
}
