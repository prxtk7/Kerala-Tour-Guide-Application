package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/** One entry of {@code GET /itineraries} (TECHNICAL_DESIGN §C9.3; FR-060). */
public final class ItinerarySummary {

    @SerializedName("id")
    private long id;

    @SerializedName("title")
    @Nullable
    private String title;

    @SerializedName("start_date")
    @Nullable
    private String startDate;

    @SerializedName("end_date")
    @Nullable
    private String endDate;

    @SerializedName("trip_style")
    @Nullable
    private String tripStyle;

    @SerializedName("feasibility_status")
    @Nullable
    private String feasibilityStatus;

    @SerializedName("scheduled_stops")
    private int scheduledStops;

    @SerializedName("unscheduled_stops")
    private int unscheduledStops;

    @SerializedName("updated_at")
    @Nullable
    private String updatedAt;

    public long getId() {
        return id;
    }

    @NonNull
    public String getTitle() {
        return title == null ? "" : title;
    }

    @Nullable
    public String getStartDate() {
        return startDate;
    }

    @Nullable
    public String getEndDate() {
        return endDate;
    }

    @Nullable
    public String getTripStyle() {
        return tripStyle;
    }

    @Nullable
    public String getFeasibilityStatus() {
        return feasibilityStatus;
    }

    public int getScheduledStops() {
        return scheduledStops;
    }

    public int getUnscheduledStops() {
        return unscheduledStops;
    }

    @Nullable
    public String getUpdatedAt() {
        return updatedAt;
    }

    public boolean isUsable() {
        return id > 0 && title != null && startDate != null && endDate != null;
    }
}
