package com.keralaexplorer.app.ui.itinerary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.ItineraryJson;
import com.keralaexplorer.app.data.model.ItineraryResponse;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Itinerary wording (FR-053, FR-056, FR-061, AC-031): every API code has its own message, travel
 * estimates are marked, the planned visit length is never presented as the curated one, and no
 * text calls a plan optimal.
 */
public class ItineraryLabelsTest {

    /** Issue codes of the M6 API (ITINERARY_ENGINE §7). */
    private static final List<String> ISSUE_CODES = Arrays.asList("VISIT_DURATION_DEFAULTED",
            "VISIT_DURATION_CAPPED", "WAITED_FOR_OPENING", "DAY_ALREADY_ENDED", "HOURS_UNVERIFIED", "HOURS_UNKNOWN",
            "OUTSIDE_LISTED_HOURS", "TRAVEL_TIME_ESTIMATED", "DESTINATION_INACTIVE",
            "CLOSED_ON_DAY", "CLOSES_BEFORE_VISIT_ENDS", "WAIT_TOO_LONG", "NO_ROUTE",
            "DAY_WINDOW_EXCEEDED");

    private static final List<String> REASONS = Arrays.asList("CLOSED_ON_ALL_TRIP_DAYS",
            "VISIT_LONGER_THAN_OPENING", "VISIT_LONGER_THAN_DAY", "UNREACHABLE",
            "TOO_FAR_FOR_DAY", "INSUFFICIENT_TIME");

    @Test
    public void everyIssueCode_hasItsOwnMessage() {
        Set<Integer> seen = new HashSet<>();
        for (String code : ISSUE_CODES) {
            int res = ItineraryLabels.issueMessage(code);
            assertNotEquals(code, R.string.issue_other, res);
            seen.add(res);
        }
        assertEquals(ISSUE_CODES.size(), seen.size());
        assertEquals(R.string.issue_other, ItineraryLabels.issueMessage("SOMETHING_NEW"));
    }

    @Test
    public void everyUnscheduledReason_hasItsOwnMessage_andNullMeansTheUserMovedIt() {
        Set<Integer> seen = new HashSet<>();
        for (String reason : REASONS) {
            int res = ItineraryLabels.reason(reason);
            assertNotEquals(reason, R.string.reason_other, res);
            seen.add(res);
        }
        assertEquals(REASONS.size(), seen.size());
        assertEquals(R.string.reason_user, ItineraryLabels.reason(null));
    }

    @Test
    public void severities_haveTextAndAnIcon_notColourAlone() {
        assertEquals(R.string.severity_violation, ItineraryLabels.severityLabel("VIOLATION"));
        assertEquals(R.string.severity_warning, ItineraryLabels.severityLabel("WARNING"));
        assertEquals(R.string.severity_info, ItineraryLabels.severityLabel("INFO"));
        assertEquals(R.drawable.ic_error, ItineraryLabels.severityIcon("VIOLATION"));
        assertEquals(R.drawable.ic_warning, ItineraryLabels.severityIcon("WARNING"));
        assertEquals(R.drawable.ic_info, ItineraryLabels.severityIcon("INFO"));
    }

    @Test
    public void feasibility_hasTitleMessageAndIcon() {
        assertEquals(R.string.feasibility_feasible, ItineraryLabels.feasibilityTitle("FEASIBLE"));
        assertEquals(R.string.feasibility_warnings,
                ItineraryLabels.feasibilityTitle("FEASIBLE_WITH_WARNINGS"));
        assertEquals(R.string.feasibility_infeasible,
                ItineraryLabels.feasibilityTitle("INFEASIBLE"));
        assertEquals(R.string.feasibility_unknown, ItineraryLabels.feasibilityTitle(null));
        assertEquals(R.string.feasibility_warnings_message,
                ItineraryLabels.feasibilityMessage("FEASIBLE_WITH_WARNINGS"));
        assertEquals(R.drawable.ic_check_circle, ItineraryLabels.feasibilityIcon("FEASIBLE"));
        assertEquals(R.drawable.ic_error, ItineraryLabels.feasibilityIcon("INFEASIBLE"));
        assertEquals(R.drawable.ic_warning,
                ItineraryLabels.feasibilityIcon("FEASIBLE_WITH_WARNINGS"));
    }

    @Test
    public void travelTimeEstimatedIssue_isShownOnceByTheBadgeAndBanner() {
        assertFalse(ItineraryLabels.isShownOnStop("TRAVEL_TIME_ESTIMATED"));
        assertTrue(ItineraryLabels.isShownOnStop("WAITED_FOR_OPENING"));
    }

    @Test
    public void legsWithoutMeasuredTimes_areEstimates() {
        ItineraryResponse itinerary = ItineraryJson.itinerary();
        ItineraryResponse.Leg leg = itinerary.getDays().get(0).getStops().get(0).getLeg();

        assertTrue(leg.isEstimated());
        assertTrue(itinerary.hasEstimatedLegs());
        ItineraryResponse.Leg measured = ItineraryJson.parse(ItineraryJson.ITINERARY.replace(
                "\"travel_duration_source\":\"ESTIMATED\"", "\"travel_duration_source\":\"OSRM\""))
                .getDays().get(0).getStops().get(0).getLeg();
        assertFalse(measured.isEstimated());
    }

    @Test
    public void visitMode_plannedEqualToListed() {
        ItineraryResponse.Stop stop = ItineraryJson.itinerary().getDays().get(0).getStops().get(0);

        assertEquals(ItineraryLabels.VisitMode.PLANNED, ItineraryLabels.visitMode(stop));
    }

    @Test
    public void visitMode_plannerLimitedLength_isNotPresentedAsTheListedOne() {
        // Listed 720 min, planned 600 min: the API has no flag for the cause, so both are shown.
        ItineraryResponse.Stop stop = ItineraryJson.itinerary().getDays().get(0).getStops().get(1);

        assertEquals(600, stop.getVisitMinutes());
        assertEquals(ItineraryLabels.VisitMode.PLANNED_DIFFERS_FROM_LISTED,
                ItineraryLabels.visitMode(stop));
    }

    @Test
    public void visitMode_userSetLength() {
        ItineraryResponse.Stop stop = ItineraryJson.itinerary().getDays().get(1).getStops().get(0);

        assertEquals(ItineraryLabels.VisitMode.USER_SET, ItineraryLabels.visitMode(stop));
    }

    @Test
    public void visitBasis_curatedOrCategoryDefault() {
        assertEquals(R.string.itinerary_visit_basis_curated,
                ItineraryLabels.visitBasis("CURATED"));
        assertEquals(R.string.itinerary_visit_basis_default,
                ItineraryLabels.visitBasis("CATEGORY_DEFAULT"));
    }

    @Test
    public void hoursAndMinutes() {
        assertArrayEquals(new int[] {1, 35}, ItineraryLabels.hoursAndMinutes(95));
        assertArrayEquals(new int[] {0, 0}, ItineraryLabels.hoursAndMinutes(-5));
    }

    @Test
    public void appStrings_neverCallAPlanOptimal() throws Exception {
        String strings = readStrings().toLowerCase(Locale.ROOT);

        assertFalse(strings.contains("optimal"));
        assertFalse(strings.contains("optimised"));
        assertFalse(strings.contains("optimized"));
    }

    @Test
    public void travelAndWaitStrings_sayEstimate() throws Exception {
        String strings = readStrings();
        for (String name : Arrays.asList("itinerary_totals", "itinerary_wait",
                "itinerary_visit_length", "itinerary_leg_description",
                "itinerary_leg_return_description", "edit_visit_planned")) {
            String value = value(strings, name);
            assertTrue(name + ": " + value, value.contains("Est") || value.contains("estimate"));
        }
        assertEquals("Est.", value(strings, "itinerary_est_badge"));
    }

    @Test
    public void directDistance_isLabelledApproximate_andNeverARoadDistance() throws Exception {
        String strings = readStrings();

        assertTrue(value(strings, "itinerary_form_direct_distance")
                .startsWith("Approx. direct distance"));
        String description = value(strings, "itinerary_form_direct_distance_description");
        assertTrue(description, description.contains("straight line")
                && description.contains("not a road distance"));
        String note = value(strings, "itinerary_form_direct_distance_note");
        assertTrue(note, note.contains("not a road distance"));
        for (String name : Arrays.asList("itinerary_form_direct_distance",
                "itinerary_form_direct_distance_description", "itinerary_form_direct_distance_note",
                "itinerary_form_direct_distance_none")) {
            String value = value(strings, name).toLowerCase(Locale.ROOT);
            assertFalse(name, value.contains("driv"));
            assertFalse(name, value.contains("travel time"));
            assertFalse(name, value.replace("not a road distance", "").contains("road distance"));
        }
    }

    private static void assertArrayEquals(int[] expected, int[] actual) {
        assertEquals(Arrays.toString(expected), Arrays.toString(actual));
    }

    private static String value(String strings, String name) {
        Matcher matcher = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>")
                .matcher(strings);
        assertTrue(name, matcher.find());
        return matcher.group(1);
    }

    private static String readStrings() throws Exception {
        File file = new File("src/main/res/values/strings.xml");
        if (!file.exists()) {
            file = new File("app/src/main/res/values/strings.xml");
        }
        assertTrue("strings.xml not found from " + new File(".").getAbsolutePath(), file.exists());
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
