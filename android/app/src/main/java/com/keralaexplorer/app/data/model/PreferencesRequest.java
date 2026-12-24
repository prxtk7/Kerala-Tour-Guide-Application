package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/** Body of {@code PUT /users/me/preferences}: a full replacement (TECHNICAL_DESIGN §C5.6). */
public final class PreferencesRequest {

    @SerializedName("preferred_category_codes")
    private final List<String> preferredCategoryCodes;

    @SerializedName("pace")
    private final String pace;

    @SerializedName("default_day_start_time")
    private final String defaultDayStartTime;

    @SerializedName("default_day_end_time")
    private final String defaultDayEndTime;

    /** {@code null} is omitted from the JSON; {@code true} records the questionnaire as done. */
    @SerializedName("mark_questionnaire_completed")
    @Nullable
    private final Boolean markQuestionnaireCompleted;

    public PreferencesRequest(@NonNull List<String> preferredCategoryCodes, @NonNull String pace,
                              @NonNull String defaultDayStartTime,
                              @NonNull String defaultDayEndTime,
                              boolean markQuestionnaireCompleted) {
        this.preferredCategoryCodes = new ArrayList<>(preferredCategoryCodes);
        this.pace = pace;
        this.defaultDayStartTime = defaultDayStartTime;
        this.defaultDayEndTime = defaultDayEndTime;
        this.markQuestionnaireCompleted = markQuestionnaireCompleted ? Boolean.TRUE : null;
    }

    @NonNull
    public List<String> getPreferredCategoryCodes() {
        return preferredCategoryCodes;
    }

    @NonNull
    public String getPace() {
        return pace;
    }

    @NonNull
    public String getDefaultDayStartTime() {
        return defaultDayStartTime;
    }

    @NonNull
    public String getDefaultDayEndTime() {
        return defaultDayEndTime;
    }

    @Nullable
    public Boolean getMarkQuestionnaireCompleted() {
        return markQuestionnaireCompleted;
    }
}
