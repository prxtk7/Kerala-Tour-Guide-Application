package com.keralaexplorer.app.data.selection;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Stores the selection in private {@link SharedPreferences} (TECHNICAL_DESIGN §A4: "Selection:
 * persisted locally (SharedPreferences, list of IDs)"), so it survives app restarts (FR-040).
 */
public final class SharedPreferencesSelectionStorage implements SelectionStorage {

    static final String FILE_NAME = "destination_selection";
    private static final String KEY_IDS = "destination_ids";

    @NonNull
    private final SharedPreferences preferences;

    public SharedPreferencesSelectionStorage(@NonNull Context context) {
        preferences = context.getApplicationContext()
                .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE);
    }

    @Nullable
    @Override
    public String read() {
        return preferences.getString(KEY_IDS, null);
    }

    @Override
    public void write(@NonNull String value) {
        preferences.edit().putString(KEY_IDS, value).apply();
    }
}
