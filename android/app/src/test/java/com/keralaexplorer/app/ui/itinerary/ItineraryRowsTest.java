package com.keralaexplorer.app.ui.itinerary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.model.ItineraryJson;
import com.keralaexplorer.app.data.model.ItineraryResponse;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The day view's row order (FR-052, FR-053): days with their stops, then unscheduled ones. */
public class ItineraryRowsTest {

    @Test
    public void multiDayItinerary_listsDaysStopsReturnsThenUnscheduled() {
        List<ItineraryRows.Row> rows = ItineraryRows.build(ItineraryJson.itinerary());

        List<ItineraryRows.Type> types = new ArrayList<>();
        for (ItineraryRows.Row row : rows) {
            types.add(row.type);
        }
        assertEquals(java.util.Arrays.asList(
                ItineraryRows.Type.HEADER,
                ItineraryRows.Type.DAY, ItineraryRows.Type.STOP, ItineraryRows.Type.STOP,
                ItineraryRows.Type.RETURN,
                ItineraryRows.Type.DAY, ItineraryRows.Type.STOP, ItineraryRows.Type.RETURN,
                ItineraryRows.Type.UNSCHEDULED_HEADER, ItineraryRows.Type.UNSCHEDULED), types);
    }

    @Test
    public void legsSayWhereTheyStart() {
        List<ItineraryRows.Row> rows = ItineraryRows.build(ItineraryJson.itinerary());

        assertEquals("Synthetic base", rows.get(2).from);
        assertFalse(rows.get(2).fromPreviousStop);
        assertEquals("Synthetic Fort A", rows.get(3).from);
        assertTrue(rows.get(3).fromPreviousStop);
        assertEquals("Synthetic base", rows.get(4).from);
    }

    @Test
    public void keysAreUnique() {
        Set<Long> keys = new HashSet<>();
        for (ItineraryRows.Row row : ItineraryRows.build(ItineraryJson.itinerary())) {
            assertTrue("duplicate key " + row.key, keys.add(row.key));
        }
    }

    @Test
    public void dayWithoutStops_hasAnEmptyRow_andNoUnscheduledSectionWhenNoneAre() {
        ItineraryResponse itinerary = ItineraryJson.parse(ItineraryJson.ITINERARY
                .replaceFirst("\"stops\":\\[\\{\"stop_id\":103.*?\\]\\}\\],\"unscheduled\"",
                        "\"stops\":[]}],\"unscheduled\"")
                .replaceFirst("\"unscheduled\":\\[.*?\\],\"created_at\"",
                        "\"unscheduled\":[],\"created_at\""));

        List<ItineraryRows.Row> rows = ItineraryRows.build(itinerary);

        assertEquals(ItineraryRows.Type.DAY_EMPTY, rows.get(rows.size() - 1).type);
        for (ItineraryRows.Row row : rows) {
            assertFalse(row.type == ItineraryRows.Type.UNSCHEDULED_HEADER);
        }
    }
}
