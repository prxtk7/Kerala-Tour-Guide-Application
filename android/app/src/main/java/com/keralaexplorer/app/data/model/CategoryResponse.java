package com.keralaexplorer.app.data.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/** {@code GET /categories} item (TECHNICAL_DESIGN §C6). */
public final class CategoryResponse {

    @SerializedName("code")
    @Nullable
    private String code;

    @SerializedName("name")
    @Nullable
    private String name;

    @SerializedName("display_order")
    private int displayOrder;

    @Nullable
    public String getCode() {
        return code;
    }

    @Nullable
    public String getName() {
        return name;
    }

    public int getDisplayOrder() {
        return displayOrder;
    }
}
