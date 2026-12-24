package com.keralaexplorer.app.data.selection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The trip selection (FR-040): at most 20, order kept, written through, survives reloads. */
public class SelectionStoreTest {

    @Test
    public void addAndRemove_keepOrder_andWriteThrough() {
        SelectionStorage.InMemory storage = new SelectionStorage.InMemory();
        SelectionStore store = new SelectionStore(storage);

        assertEquals(SelectionStore.AddResult.ADDED, store.add(7));
        assertEquals(SelectionStore.AddResult.ADDED, store.add(3));
        assertEquals(SelectionStore.AddResult.ALREADY_SELECTED, store.add(7));
        assertEquals(Arrays.asList(7L, 3L), store.getIds());
        assertEquals("7,3", storage.read());

        assertTrue(store.remove(7));
        assertFalse(store.remove(7));
        assertEquals(Collections.singletonList(3L), store.getIds());
        assertEquals("3", storage.read());
    }

    @Test
    public void selectionSurvivesANewStoreOnTheSameStorage() {
        SelectionStorage.InMemory storage = new SelectionStorage.InMemory();
        SelectionStore first = new SelectionStore(storage);
        first.add(11);
        first.add(5);

        SelectionStore restarted = new SelectionStore(storage);

        assertEquals(Arrays.asList(11L, 5L), restarted.getIds());
        assertTrue(restarted.contains(5));
    }

    @Test
    public void the21stDestination_isRefused_andNothingChanges() {
        SelectionStorage.InMemory storage = new SelectionStorage.InMemory();
        SelectionStore store = new SelectionStore(storage);
        for (long id = 1; id <= SelectionStore.MAX_DESTINATIONS; id++) {
            assertEquals(SelectionStore.AddResult.ADDED, store.add(id));
        }
        String before = storage.read();

        assertTrue(store.isFull());
        assertEquals(SelectionStore.AddResult.FULL, store.add(21));
        assertEquals(20, store.size());
        assertFalse(store.contains(21));
        assertEquals(before, storage.read());
        // An already selected one is still reported as selected, and removing frees a place.
        assertEquals(SelectionStore.AddResult.ALREADY_SELECTED, store.add(20));
        store.remove(1);
        assertEquals(SelectionStore.AddResult.ADDED, store.add(21));
    }

    @Test
    public void damagedStoredValue_isReadLeniently() {
        SelectionStorage.InMemory storage = new SelectionStorage.InMemory();
        storage.write("4,x,,-2,0,4, 9 ,99999999999999999999");

        assertEquals(Arrays.asList(4L, 9L), new SelectionStore(storage).getIds());
    }

    @Test
    public void storedValueLongerThanTheLimit_keepsTheFirst20() {
        List<String> parts = new ArrayList<>();
        for (int id = 1; id <= 25; id++) {
            parts.add(String.valueOf(id));
        }
        SelectionStorage.InMemory storage = new SelectionStorage.InMemory();
        storage.write(String.join(",", parts));

        SelectionStore store = new SelectionStore(storage);

        assertEquals(20, store.size());
        assertEquals(Long.valueOf(20), store.getIds().get(19));
    }

    @Test(expected = IllegalArgumentException.class)
    public void nonPositiveId_isRejected() {
        new SelectionStore(new SelectionStorage.InMemory()).add(0);
    }

    // ------------------------------------------------------------------ removeAll (FR-055)

    @Test
    public void removeAll_removesOnlyTheGivenIds_keepsTheOthersInOrder_withOneWrite() {
        CountingStorage storage = new CountingStorage();
        SelectionStore store = new SelectionStore(storage);
        store.add(1);
        store.add(2);
        store.add(3);
        store.add(4);
        int writesBefore = storage.writes;

        assertEquals(2, store.removeAll(Arrays.asList(1L, 3L)));

        assertEquals(Arrays.asList(2L, 4L), store.getIds());
        assertEquals(writesBefore + 1, storage.writes);
        assertEquals("2,4", storage.read());
        assertEquals(Arrays.asList(2L, 4L), new SelectionStore(storage).getIds());
    }

    @Test
    public void removeAll_ignoresIdsThatAreNotSelected_andWritesNothingWhenNoneWere() {
        CountingStorage storage = new CountingStorage();
        SelectionStore store = new SelectionStore(storage);
        store.add(5);
        int writesBefore = storage.writes;

        assertEquals(0, store.removeAll(Arrays.asList(6L, 7L)));
        assertEquals(0, store.removeAll(Collections.emptyList()));

        assertEquals(Collections.singletonList(5L), store.getIds());
        assertEquals(writesBefore, storage.writes);
    }

    @Test
    public void removeAll_ofEverySelectedId_leavesAnEmptyStoredSelection() {
        CountingStorage storage = new CountingStorage();
        SelectionStore store = new SelectionStore(storage);
        store.add(8);
        store.add(9);

        assertEquals(2, store.removeAll(Arrays.asList(9L, 8L, 8L, null)));

        assertEquals(0, store.size());
        assertEquals("", storage.read());
        assertTrue(new SelectionStore(storage).getIds().isEmpty());
    }

    /** In-memory storage that counts writes. */
    private static final class CountingStorage implements SelectionStorage {
        private String value;
        int writes;

        @Override
        public String read() {
            return value;
        }

        @Override
        public void write(String value) {
            this.value = value;
            writes++;
        }
    }
}
