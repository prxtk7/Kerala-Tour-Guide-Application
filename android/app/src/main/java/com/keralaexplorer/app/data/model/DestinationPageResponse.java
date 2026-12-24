package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import java.util.Collections;
import java.util.List;

/** Paginated {@code GET /destinations} response (TECHNICAL_DESIGN §C2.3, §C7.2). */
public final class DestinationPageResponse {

    @SerializedName("items")
    @Nullable
    private List<DestinationSummaryResponse> items;

    @SerializedName("page")
    private int page;

    @SerializedName("page_size")
    private int pageSize;

    @SerializedName("total_items")
    private int totalItems;

    @SerializedName("total_pages")
    private int totalPages;

    @NonNull
    public List<DestinationSummaryResponse> getItems() {
        return items == null ? Collections.emptyList() : items;
    }

    public int getPage() {
        return page;
    }

    public int getPageSize() {
        return pageSize;
    }

    public int getTotalItems() {
        return totalItems;
    }

    public int getTotalPages() {
        return totalPages;
    }

    /** The envelope fields the app relies on are present and consistent. */
    public boolean isValid() {
        return items != null && page >= 1 && totalItems >= 0 && totalPages >= 0;
    }
}
