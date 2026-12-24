package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;

import com.google.gson.annotations.SerializedName;

/** Body of {@code PATCH /itineraries/{id}} (TECHNICAL_DESIGN §C9.5; FR-062). */
public final class TitleUpdateRequest {

    @SerializedName("title")
    private final String title;

    public TitleUpdateRequest(@NonNull String title) {
        this.title = title;
    }

    @NonNull
    public String getTitle() {
        return title;
    }
}
