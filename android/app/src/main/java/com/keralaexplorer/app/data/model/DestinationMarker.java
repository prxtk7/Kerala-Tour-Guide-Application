package com.keralaexplorer.app.data.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/** One item of {@code GET /destinations/markers} (TECHNICAL_DESIGN §C7.3). */
public final class DestinationMarker {

    @SerializedName("id")
    private long id;

    @SerializedName("name")
    @Nullable
    private String name;

    @SerializedName("latitude")
    @Nullable
    private Double latitude;

    @SerializedName("longitude")
    @Nullable
    private Double longitude;

    @SerializedName("primary_category_code")
    @Nullable
    private String primaryCategoryCode;

    public DestinationMarker() {
    }

    public DestinationMarker(long id, @Nullable String name, @Nullable Double latitude,
                             @Nullable Double longitude, @Nullable String primaryCategoryCode) {
        this.id = id;
        this.name = name;
        this.latitude = latitude;
        this.longitude = longitude;
        this.primaryCategoryCode = primaryCategoryCode;
    }

    public long getId() {
        return id;
    }

    @Nullable
    public String getName() {
        return name;
    }

    @Nullable
    public Double getLatitude() {
        return latitude;
    }

    @Nullable
    public Double getLongitude() {
        return longitude;
    }

    @Nullable
    public String getPrimaryCategoryCode() {
        return primaryCategoryCode;
    }

    /** Has an ID, a name and coordinates within WGS 84 ranges. */
    public boolean isPlaceable() {
        return id > 0 && name != null && !name.isEmpty()
                && latitude != null && longitude != null
                && !latitude.isNaN() && !longitude.isNaN()
                && latitude >= -90 && latitude <= 90
                && longitude >= -180 && longitude <= 180;
    }
}
