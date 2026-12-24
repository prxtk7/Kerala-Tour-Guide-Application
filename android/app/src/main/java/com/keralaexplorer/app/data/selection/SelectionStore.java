package com.keralaexplorer.app.data.selection;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The trip selection held on the device (FR-040; PRODUCT_REQUIREMENTS glossary "Selection"):
 * destination IDs in the order they were added, at most {@link #MAX_DESTINATIONS}. It is held on
 * the device and used by guests and signed-in users alike, but it lasts only for one session or
 * one period of guest browsing: {@link SessionScopedTokenStore} empties it whenever a session
 * starts or ends, so a selection never passes from one person to another on a shared device.
 * Every change is written through to the {@link SelectionStorage} at once.
 */
public final class SelectionStore {

    /** Maximum destinations in a selection (FR-040; one itinerary takes 1–20, FR-050). */
    public static final int MAX_DESTINATIONS = 20;

    /** Outcome of {@link #add(long)}. */
    public enum AddResult {
        ADDED,
        ALREADY_SELECTED,
        /** The selection already holds {@link #MAX_DESTINATIONS}; nothing changed. */
        FULL
    }

    private static final String SEPARATOR = ",";

    @NonNull
    private final SelectionStorage storage;
    @NonNull
    private final LinkedHashSet<Long> ids;

    public SelectionStore(@NonNull SelectionStorage storage) {
        this.storage = storage;
        this.ids = decode(storage.read());
    }

    /** Selected IDs in the order they were added. */
    @NonNull
    public synchronized List<Long> getIds() {
        return Collections.unmodifiableList(new ArrayList<>(ids));
    }

    public synchronized int size() {
        return ids.size();
    }

    public synchronized boolean contains(long id) {
        return ids.contains(id);
    }

    public synchronized boolean isFull() {
        return ids.size() >= MAX_DESTINATIONS;
    }

    @NonNull
    public synchronized AddResult add(long id) {
        if (id <= 0) {
            throw new IllegalArgumentException("destination IDs are positive: " + id);
        }
        if (ids.contains(id)) {
            return AddResult.ALREADY_SELECTED;
        }
        if (ids.size() >= MAX_DESTINATIONS) {
            return AddResult.FULL;
        }
        ids.add(id);
        save();
        return AddResult.ADDED;
    }

    /** Returns {@code true} when {@code id} was selected. */
    public synchronized boolean remove(long id) {
        boolean removed = ids.remove(id);
        if (removed) {
            save();
        }
        return removed;
    }

    /**
     * Removes every ID in {@code toRemove} that is selected, with one write; IDs that are not
     * selected are ignored and every other selected ID is kept. Used once an itinerary made from
     * the selection has been saved (FR-055). Returns how many were removed.
     */
    public synchronized int removeAll(@NonNull Collection<Long> toRemove) {
        int before = ids.size();
        for (Long id : toRemove) {
            if (id != null) {
                ids.remove(id);
            }
        }
        int removed = before - ids.size();
        if (removed > 0) {
            save();
        }
        return removed;
    }

    /** Empties the selection (session start or end); returns {@code true} when it held any. */
    public synchronized boolean clear() {
        if (ids.isEmpty()) {
            return false;
        }
        ids.clear();
        save();
        return true;
    }

    private void save() {
        storage.write(encode(ids));
    }

    @NonNull
    static String encode(@NonNull Set<Long> ids) {
        StringBuilder out = new StringBuilder();
        for (Long id : ids) {
            if (out.length() > 0) {
                out.append(SEPARATOR);
            }
            out.append(id);
        }
        return out.toString();
    }

    /**
     * Reads a stored value leniently: entries that are not positive integers and repeats are
     * dropped, and at most {@link #MAX_DESTINATIONS} are kept, so a damaged value never blocks
     * the app.
     */
    @NonNull
    static LinkedHashSet<Long> decode(@Nullable String value) {
        LinkedHashSet<Long> result = new LinkedHashSet<>();
        if (value == null || value.isEmpty()) {
            return result;
        }
        for (String part : value.split(SEPARATOR, -1)) {
            if (result.size() >= MAX_DESTINATIONS) {
                break;
            }
            try {
                long id = Long.parseLong(part.trim());
                if (id > 0) {
                    result.add(id);
                }
            } catch (NumberFormatException ignored) {
                // Skip a damaged entry.
            }
        }
        return result;
    }
}
