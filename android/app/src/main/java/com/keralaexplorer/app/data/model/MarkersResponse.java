package com.keralaexplorer.app.data.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import java.util.List;

/** {@code GET /destinations/markers}: all active destinations, ordered by ID (§C7.3). */
public final class MarkersResponse {

    @SerializedName("items")
    @Nullable
    private List<DestinationMarker> items;

    @Nullable
    public List<DestinationMarker> getItems() {
        return items;
    }
}
