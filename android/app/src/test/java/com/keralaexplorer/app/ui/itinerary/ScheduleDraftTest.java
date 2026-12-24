package com.keralaexplorer.app.ui.itinerary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.model.ItineraryJson;
import com.keralaexplorer.app.data.model.ScheduleUpdateRequest;

import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** The schedule editor's draft (FR-054) and the {@code PUT /schedule} body it produces. */
public class ScheduleDraftTest {

    private ScheduleDraft draft;

    @Before
    public void setUp() {
        draft = ScheduleDraft.from(ItineraryJson.itinerary());
    }

    @Test
    public void fromItinerary_keepsTheSavedLayout_andIsUnchanged() {
        assertEquals(41, draft.getItineraryId());
        assertEquals(3, draft.getVersion());
        assertEquals(2, draft.getDays().size());
        assertEquals(2, draft.getDays().get(0).getStops().size());
        assertEquals(9 * 60, draft.getDays().get(0).getStartMinutes());
        assertEquals(1, draft.getUnscheduled().size());
        assertEquals("CLOSED_ON_ALL_TRIP_DAYS", draft.getUnscheduled().get(0).reason);
        assertEquals(Integer.valueOf(45), draft.effectiveOverride(103));
        assertFalse(draft.isChanged());
    }

    @Test
    public void unchangedDraft_requestRepeatsTheLayout_withoutOverrides() {
        ScheduleUpdateRequest request = draft.toRequest();

        assertEquals(3, request.getVersion());
        assertEquals(Arrays.asList(101L, 102L), request.getDays().get(0).getStopIds());
        assertEquals("09:00", request.getDays().get(0).getDayStartTime());
        assertEquals("17:00", request.getDays().get(1).getDayEndTime());
        assertTrue(request.getDays().get(0).getVisitMinutesOverrides().isEmpty());
        assertEquals(Collections.singletonList(104L), request.getUnscheduledStopIds());
        assertTrue(request.getRemovedStopIds().isEmpty());
    }

    @Test
    public void reorder_withinADay() {
        assertFalse(draft.moveUp(101));
        assertTrue(draft.moveDown(101));
        assertFalse(draft.moveDown(101));

        assertEquals(Arrays.asList(102L, 101L), draft.toRequest().getDays().get(0).getStopIds());
        assertTrue(draft.isChanged());

        assertTrue(draft.moveUp(101));
        assertFalse(draft.isChanged());
    }

    @Test
    public void moveToAnotherDay_appendsTheStop() {
        assertTrue(draft.moveToDay(101, 2));
        assertFalse(draft.moveToDay(101, 2));
        assertFalse(draft.moveToDay(101, 9));

        ScheduleUpdateRequest request = draft.toRequest();
        assertEquals(Collections.singletonList(102L), request.getDays().get(0).getStopIds());
        assertEquals(Arrays.asList(103L, 101L), request.getDays().get(1).getStopIds());
        assertEquals(2, draft.dayOf(101).dayNumber);
    }

    @Test
    public void unscheduledStop_canBeAddedToADay() {
        assertTrue(draft.moveToDay(104, 1));

        ScheduleUpdateRequest request = draft.toRequest();
        assertEquals(Arrays.asList(101L, 102L, 104L), request.getDays().get(0).getStopIds());
        assertTrue(request.getUnscheduledStopIds().isEmpty());
    }

    @Test
    public void unschedule_movesTheStopOut_withNoReason() {
        assertTrue(draft.unschedule(102));
        assertFalse(draft.unschedule(104));

        assertEquals(Arrays.asList(104L, 102L), draft.toRequest().getUnscheduledStopIds());
        assertNull(draft.find(102).reason);
    }

    @Test
    public void remove_andRestore() {
        assertTrue(draft.remove(103));
        assertEquals(Collections.singletonList(103L), draft.toRequest().getRemovedStopIds());
        assertTrue(draft.toRequest().getDays().get(1).getStopIds().isEmpty());

        assertTrue(draft.restore(103));
        assertTrue(draft.toRequest().getRemovedStopIds().isEmpty());
        assertTrue(draft.toRequest().getUnscheduledStopIds().contains(103L));
    }

    @Test
    public void theLastStopCannotBeRemoved() {
        assertTrue(draft.remove(101));
        assertTrue(draft.remove(102));
        assertTrue(draft.remove(103));
        assertFalse(draft.canRemove(104));
        assertFalse(draft.remove(104));
    }

    @Test
    public void visitLength_isLimitedTo10To600Minutes() {
        assertFalse(draft.setVisitMinutes(101, 9));
        assertFalse(draft.setVisitMinutes(101, 601));
        assertFalse(draft.setVisitMinutes(104, 60)); // unscheduled
        assertTrue(draft.setVisitMinutes(101, 600));

        assertEquals(Integer.valueOf(600), draft.effectiveOverride(101));
        assertEquals(Collections.singletonMap("101", 600),
                draft.toRequest().getDays().get(0).getVisitMinutesOverrides());
    }

    @Test
    public void clearingASavedOverride_sendsAnExplicitNull() {
        assertTrue(draft.setVisitMinutes(103, null));

        assertNull(draft.effectiveOverride(103));
        assertTrue(draft.hasOverrideChange(103));
        assertTrue(draft.toRequest().getDays().get(1).getVisitMinutesOverrides()
                .containsKey("103"));
        assertNull(draft.toRequest().getDays().get(1).getVisitMinutesOverrides().get("103"));
        assertTrue(draft.isChanged());
    }

    @Test
    public void settingTheSavedValueAgain_isNoChange() {
        assertTrue(draft.setVisitMinutes(103, 45));

        assertFalse(draft.hasOverrideChange(103));
        assertFalse(draft.isChanged());
    }

    @Test
    public void dayWindow_isCheckedBeforeSaving() {
        assertTrue(draft.setDayWindow(2, 17 * 60, 10 * 60));

        assertEquals(Collections.singletonList(2), draft.invalidDayWindows());
        assertTrue(draft.setDayWindow(2, 8 * 60, 20 * 60));
        assertTrue(draft.invalidDayWindows().isEmpty());
        assertEquals("08:00", draft.toRequest().getDays().get(1).getDayStartTime());
    }

    @Test
    public void copy_isIndependent() {
        ScheduleDraft copy = draft.copy();
        copy.moveDown(101);

        assertFalse(draft.isChanged());
        assertTrue(copy.isChanged());
    }

    @Test
    public void everyStopIsListedExactlyOnce() {
        draft.moveToDay(104, 2);
        draft.unschedule(101);
        draft.remove(102);

        ScheduleUpdateRequest request = draft.toRequest();
        java.util.List<Long> all = new java.util.ArrayList<>();
        for (ScheduleUpdateRequest.Day day : request.getDays()) {
            all.addAll(day.getStopIds());
        }
        all.addAll(request.getUnscheduledStopIds());
        all.addAll(request.getRemovedStopIds());
        Collections.sort(all);
        assertEquals(Arrays.asList(101L, 102L, 103L, 104L), all);
    }
}
