package com.keralaexplorer.app.ui.selection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Selection rows keep the selection order and mark destinations that are no longer listed. */
public class SelectionRowTest {

    @Test
    public void rowsFollowSelectionOrder_andMarkUnlistedDestinations() {
        Map<Long, String> active = new HashMap<>();
        active.put(1L, "Synthetic Place A");
        active.put(3L, "Synthetic Place C");

        List<SelectionRow> rows = SelectionRow.build(Arrays.asList(3L, 2L, 1L), active);

        assertEquals(3, rows.size());
        assertEquals(3L, rows.get(0).getId());
        assertEquals("Synthetic Place C", rows.get(0).getName());
        assertFalse(rows.get(1).isAvailable());
        assertNull(rows.get(1).getName());
        assertTrue(rows.get(2).isAvailable());
    }
}
