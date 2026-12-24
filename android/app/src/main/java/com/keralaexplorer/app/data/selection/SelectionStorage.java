package com.keralaexplorer.app.data.selection;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Persists the encoded selection; {@link SelectionStore} owns the format. */
public interface SelectionStorage {

    /** The stored value, or {@code null} when nothing was stored. */
    @Nullable
    String read();

    void write(@NonNull String value);

    /** Keeps the value in memory only; for tests and previews. */
    final class InMemory implements SelectionStorage {
        @Nullable
        private String value;

        @Nullable
        @Override
        public synchronized String read() {
            return value;
        }

        @Override
        public synchronized void write(@NonNull String value) {
            this.value = value;
        }
    }
}
