package com.keralaexplorer.app.ui.selection;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** One selected destination; {@code name} is {@code null} when it is no longer listed. */
public final class SelectionRow {

    private final long id;
    @Nullable
    private final String name;

    public SelectionRow(long id, @Nullable String name) {
        this.id = id;
        this.name = name;
    }

    public long getId() {
        return id;
    }

    /** Name from the active catalogue, or {@code null} when the destination is no longer listed. */
    @Nullable
    public String getName() {
        return name;
    }

    public boolean isAvailable() {
        return name != null;
    }

    /**
     * Rows in selection order. IDs missing from {@code activeNames} (deactivated or removed from
     * the catalogue, FR-026) stay in the selection, marked unavailable, until the user removes
     * them: the device never drops a choice silently.
     */
    @NonNull
    public static List<SelectionRow> build(@NonNull List<Long> ids,
                                           @NonNull Map<Long, String> activeNames) {
        List<SelectionRow> rows = new ArrayList<>(ids.size());
        for (Long id : ids) {
            rows.add(new SelectionRow(id, activeNames.get(id)));
        }
        return Collections.unmodifiableList(rows);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SelectionRow)) {
            return false;
        }
        SelectionRow that = (SelectionRow) o;
        return id == that.id && Objects.equals(name, that.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name);
    }
}
