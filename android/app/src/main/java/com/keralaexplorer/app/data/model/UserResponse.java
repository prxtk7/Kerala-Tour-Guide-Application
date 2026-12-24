package com.keralaexplorer.app.data.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/** User object of {@code GET /users/me} and auth responses (TECHNICAL_DESIGN §C5.1). */
public final class UserResponse {

    @SerializedName("id")
    private long id;

    @SerializedName("email")
    @Nullable
    private String email;

    @SerializedName("display_name")
    @Nullable
    private String displayName;

    @SerializedName("questionnaire_completed")
    private boolean questionnaireCompleted;

    @SerializedName("created_at")
    @Nullable
    private String createdAt;

    public long getId() {
        return id;
    }

    @Nullable
    public String getEmail() {
        return email;
    }

    @Nullable
    public String getDisplayName() {
        return displayName;
    }

    public boolean isQuestionnaireCompleted() {
        return questionnaireCompleted;
    }

    /** ISO 8601 UTC timestamp. */
    @Nullable
    public String getCreatedAt() {
        return createdAt;
    }

    /** True when the fields the app displays are present. */
    public boolean isComplete() {
        return id > 0 && email != null && displayName != null;
    }
}
