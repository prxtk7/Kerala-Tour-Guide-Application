package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import java.util.Collections;
import java.util.List;

/** Destination summary object (TECHNICAL_DESIGN §C7.1). Unknown fields are ignored. */
public class DestinationSummaryResponse {

    public static final String BASIS_CURATED = "CURATED";
    public static final String BASIS_CATEGORY_DEFAULT = "CATEGORY_DEFAULT";

    public static final String HOURS_VERIFIED = "VERIFIED";
    public static final String HOURS_UNVERIFIED = "UNVERIFIED";
    public static final String HOURS_UNKNOWN = "UNKNOWN";
    public static final String HOURS_ALWAYS_OPEN = "ALWAYS_OPEN";

    @SerializedName("id")
    private long id;

    @SerializedName("slug")
    @Nullable
    private String slug;

    @SerializedName("name")
    @Nullable
    private String name;

    @SerializedName("short_description")
    @Nullable
    private String shortDescription;

    @SerializedName("district")
    @Nullable
    private CodeName district;

    @SerializedName("primary_category")
    @Nullable
    private CodeName primaryCategory;

    @SerializedName("category_codes")
    @Nullable
    private List<String> categoryCodes;

    @SerializedName("latitude")
    @Nullable
    private Double latitude;

    @SerializedName("longitude")
    @Nullable
    private Double longitude;

    @SerializedName("visit_minutes")
    @Nullable
    private Integer visitMinutes;

    @SerializedName("visit_duration_basis")
    @Nullable
    private String visitDurationBasis;

    @SerializedName("opening_hours_status")
    @Nullable
    private String openingHoursStatus;

    @SerializedName("image_url")
    @Nullable
    private String imageUrl;

    @SerializedName("image_alt_text")
    @Nullable
    private String imageAltText;

    @SerializedName("is_active")
    private boolean active = true;

    public long getId() {
        return id;
    }

    @Nullable
    public String getSlug() {
        return slug;
    }

    @Nullable
    public String getName() {
        return name;
    }

    @Nullable
    public String getShortDescription() {
        return shortDescription;
    }

    @Nullable
    public CodeName getDistrict() {
        return district;
    }

    @Nullable
    public CodeName getPrimaryCategory() {
        return primaryCategory;
    }

    @NonNull
    public List<String> getCategoryCodes() {
        return categoryCodes == null ? Collections.emptyList() : categoryCodes;
    }

    @Nullable
    public Double getLatitude() {
        return latitude;
    }

    @Nullable
    public Double getLongitude() {
        return longitude;
    }

    /** Curated or category-default visit length in minutes; {@code null} if absent. */
    @Nullable
    public Integer getVisitMinutes() {
        return visitMinutes;
    }

    @Nullable
    public String getVisitDurationBasis() {
        return visitDurationBasis;
    }

    @Nullable
    public String getOpeningHoursStatus() {
        return openingHoursStatus;
    }

    @Nullable
    public String getImageUrl() {
        return imageUrl;
    }

    @Nullable
    public String getImageAltText() {
        return imageAltText;
    }

    public boolean isActive() {
        return active;
    }

    /** The minimum the app needs to list and open a destination. */
    public boolean isUsable() {
        return id > 0 && name != null && !name.isEmpty();
    }
}
