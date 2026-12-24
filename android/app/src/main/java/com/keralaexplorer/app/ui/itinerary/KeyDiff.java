package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Updates an adapter from one list of row keys to the next. Rows with the same key are the same
 * item; their content is always rebound because times and estimates change on every save.
 */
final class KeyDiff extends DiffUtil.Callback {

    private final long[] before;
    private final long[] after;

    private KeyDiff(@NonNull long[] before, @NonNull long[] after) {
        this.before = before;
        this.after = after;
    }

    static void dispatch(@NonNull RecyclerView.Adapter<?> adapter, @NonNull long[] before,
                         @NonNull long[] after) {
        DiffUtil.calculateDiff(new KeyDiff(before, after), true).dispatchUpdatesTo(adapter);
    }

    @Override
    public int getOldListSize() {
        return before.length;
    }

    @Override
    public int getNewListSize() {
        return after.length;
    }

    @Override
    public boolean areItemsTheSame(int oldPosition, int newPosition) {
        return before[oldPosition] == after[newPosition];
    }

    @Override
    public boolean areContentsTheSame(int oldPosition, int newPosition) {
        return false;
    }
}
