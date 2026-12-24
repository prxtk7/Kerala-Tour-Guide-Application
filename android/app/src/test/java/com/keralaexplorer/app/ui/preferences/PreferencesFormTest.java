package com.keralaexplorer.app.ui.preferences;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.model.Preferences;
import com.keralaexplorer.app.data.model.PreferencesRequest;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** Client-side checks mirroring TECHNICAL_DESIGN §C5.6 (FR-010, FR-011). */
public class PreferencesFormTest {

    @Test
    public void defaults_matchTheServerDefaults() {
        PreferencesForm form = PreferencesForm.defaults();

        assertEquals("MODERATE", form.getPace());
        assertEquals("09:00", PreferencesForm.formatClock(form.getStartMinutes()));
        assertEquals("18:00", PreferencesForm.formatClock(form.getEndMinutes()));
        assertTrue(form.getCategoryCodes().isEmpty());
        assertNull(form.windowProblem());
    }

    @Test
    public void window_boundaries() {
        assertNull(PreferencesForm.windowProblem(9 * 60, 11 * 60));
        assertEquals(PreferencesForm.WindowProblem.TOO_SHORT,
                PreferencesForm.windowProblem(9 * 60, 11 * 60 - 1));
        assertNull(PreferencesForm.windowProblem(6 * 60, 22 * 60));
        assertEquals(PreferencesForm.WindowProblem.TOO_LONG,
                PreferencesForm.windowProblem(6 * 60, 22 * 60 + 1));
        assertEquals(PreferencesForm.WindowProblem.END_NOT_AFTER_START,
                PreferencesForm.windowProblem(18 * 60, 9 * 60));
        assertEquals(PreferencesForm.WindowProblem.END_NOT_AFTER_START,
                PreferencesForm.windowProblem(9 * 60, 9 * 60));
    }

    @Test
    public void atMostTwelveCategories() {
        PreferencesForm form = PreferencesForm.defaults();
        for (int i = 0; i < PreferencesForm.MAX_CATEGORIES; i++) {
            assertTrue(form.setCategorySelected("SYNTHETIC_" + i, true));
        }

        assertFalse(form.setCategorySelected("SYNTHETIC_X", true));
        assertEquals(12, form.getCategoryCodes().size());
        assertTrue(form.setCategorySelected("SYNTHETIC_0", true));
        assertTrue(form.setCategorySelected("SYNTHETIC_0", false));
        assertTrue(form.setCategorySelected("SYNTHETIC_X", true));
    }

    @Test
    public void request_ordersKnownCategories_byDisplayOrder_andKeepsUnknownOnes() {
        PreferencesForm form = PreferencesForm.from(new Preferences(
                Arrays.asList("SYNTHETIC_GONE", "SYNTHETIC_B"), "RELAXED", "08:30", "18:30", false));
        form.setCategorySelected("SYNTHETIC_A", true);

        PreferencesRequest request = form.toRequest(Arrays.asList(
                new CodeName("SYNTHETIC_A", "A"), new CodeName("SYNTHETIC_B", "B")), true);

        assertEquals(Arrays.asList("SYNTHETIC_A", "SYNTHETIC_B", "SYNTHETIC_GONE"),
                request.getPreferredCategoryCodes());
        assertEquals("RELAXED", request.getPace());
        assertEquals("08:30", request.getDefaultDayStartTime());
        assertEquals("18:30", request.getDefaultDayEndTime());
        assertEquals(Boolean.TRUE, request.getMarkQuestionnaireCompleted());
        assertNull(form.toRequest(Collections.emptyList(), false).getMarkQuestionnaireCompleted());
    }

    @Test
    public void clock_roundTrips() {
        assertEquals(0, PreferencesForm.parseClock("00:00"));
        assertEquals(23 * 60 + 59, PreferencesForm.parseClock("23:59"));
        assertEquals("07:05", PreferencesForm.formatClock(7 * 60 + 5));
    }

    @Test(expected = IllegalArgumentException.class)
    public void malformedClock_isRejected() {
        PreferencesForm.parseClock("7:05");
    }

    @Test(expected = IllegalArgumentException.class)
    public void unknownPace_isRejected() {
        PreferencesForm.defaults().setPace("FAST");
    }

    @Test
    public void incompletePreferences_areDetected() {
        assertFalse(new Preferences(Collections.emptyList(), "FAST", "09:00", "18:00", false)
                .isComplete());
        assertFalse(new Preferences(Collections.emptyList(), "MODERATE", "9:00", "18:00", false)
                .isComplete());
        assertFalse(new Preferences().isComplete());
        assertTrue(new Preferences(Collections.emptyList(), "PACKED", "06:00", "22:00", true)
                .isComplete());
    }
}
