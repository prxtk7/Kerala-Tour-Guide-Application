package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import java.util.Collections;
import java.util.List;

/** {@code GET /itineraries}: the user's itineraries, newest first (TECHNICAL_DESIGN §C9.3). */
public final class ItineraryPageResponse {

    @SerializedName("items")
    @Nullable
    private List<ItinerarySummary> items;

    @SerializedName("page")
    private int page;

    @SerializedName("page_size")
    private int pageSize;

    @SerializedName("total_items")
    private int totalItems;

    @SerializedName("total_pages")
    private int totalPages;

    @NonNull
    public List<ItinerarySummary> getItems() {
        return items == null ? Collections.emptyList() : Collections.unmodifiableList(items);
    }

    public int getPage() {
        return page;
    }

    public int getTotalItems() {
        return totalItems;
    }

    public int getTotalPages() {
        return totalPages;
    }

    public boolean isValid() {
        if (items == null || page < 1 || totalItems < 0 || totalPages < 0) {
            return false;
        }
        for (ItinerarySummary item : items) {
            if (item == null || !item.isUsable()) {
                return false;
            }
        }
        return true;
    }
}
