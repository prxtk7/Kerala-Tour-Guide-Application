package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** A value delivered once through LiveData, such as a confirmation message. */
public final class OneShot<T> {

    @NonNull
    private final T value;
    private boolean consumed;

    public OneShot(@NonNull T value) {
        this.value = value;
    }

    /** The value the first time; {@code null} afterwards (e.g. after rotation). */
    @Nullable
    public synchronized T consume() {
        if (consumed) {
            return null;
        }
        consumed = true;
        return value;
    }
}
