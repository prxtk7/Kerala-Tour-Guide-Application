package com.keralaexplorer.app.data.selection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.auth.InMemoryTokenStore;
import com.keralaexplorer.app.data.auth.StoredTokens;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/**
 * The selection (FR-040) never passes between people on a shared device: starting or ending a
 * session empties it, a token refresh does not, and guest browsing keeps it.
 */
public class SessionScopedTokenStoreTest {

    private final SelectionStorage.InMemory storage = new SelectionStorage.InMemory();
    private final SelectionStore selection = new SelectionStore(storage);

    @Test
    public void guestSelection_staysWhileNoSessionExists() {
        InMemoryTokenStore tokens = new InMemoryTokenStore();
        new SessionScopedTokenStore(tokens, selection);
        selection.add(4);
        selection.add(9);

        assertEquals(Arrays.asList(4L, 9L), selection.getIds());
        assertEquals("4,9", storage.read());
    }

    @Test
    public void signIn_startsANewSession_andEmptiesTheGuestSelection() {
        SessionScopedTokenStore store = new SessionScopedTokenStore(new InMemoryTokenStore(), selection);
        selection.add(4);

        store.save(new StoredTokens("access-a", "refresh-a"));

        assertTrue(selection.getIds().isEmpty());
        assertEquals("", storage.read());
        assertEquals("access-a", store.read().getAccessToken());
    }

    @Test
    public void tokenRefresh_keepsTheSelection() {
        SessionScopedTokenStore store = new SessionScopedTokenStore(
                new InMemoryTokenStore("access-1", "refresh-1"), selection);
        selection.add(12);

        store.save(new StoredTokens("access-2", "refresh-2"));

        assertEquals(Collections.singletonList(12L), selection.getIds());
        assertEquals("access-2", store.read().getAccessToken());
    }

    @Test
    public void sessionEnd_emptiesTheSelection() {
        SessionScopedTokenStore store = new SessionScopedTokenStore(
                new InMemoryTokenStore("access", "refresh"), selection);
        selection.add(3);
        selection.add(5);

        store.clear();

        assertNull(store.read());
        assertTrue(selection.getIds().isEmpty());
        assertEquals("", storage.read());
    }

    @Test
    public void accountSwitch_userBNeverSeesUserASelection() {
        SessionScopedTokenStore store = new SessionScopedTokenStore(new InMemoryTokenStore(), selection);
        store.save(new StoredTokens("access-a", "refresh-a"));
        selection.add(21);
        selection.add(22);

        // A sign-in over a stored session clears first (AuthRepository), then saves.
        store.clear();
        store.save(new StoredTokens("access-b", "refresh-b"));

        assertTrue(selection.getIds().isEmpty());
        assertFalse(selection.contains(21));
    }

    @Test
    public void selectionClear_reportsWhetherAnythingWasRemoved() {
        assertFalse(selection.clear());
        selection.add(1);
        assertTrue(selection.clear());
        assertEquals(0, selection.size());
        assertEquals("", storage.read());
    }
}
