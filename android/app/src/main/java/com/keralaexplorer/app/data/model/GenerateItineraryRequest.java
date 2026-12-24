package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/**
 * Body of {@code POST /itineraries/generate} (TECHNICAL_DESIGN §C9.2; FR-050). The app always
 * sends pace and daily times explicitly: the form is pre-filled from the user's preferences.
 */
public final class GenerateItineraryRequest {

    @SerializedName("title")
    private final String title;

    @SerializedName("start_date")
    private final String startDate;

    @SerializedName("end_date")
    private final String endDate;

    @SerializedName("default_day_start_time")
    private final String defaultDayStartTime;

    @SerializedName("default_day_end_time")
    private final String defaultDayEndTime;

    @SerializedName("day_overrides")
    private final List<DayOverride> dayOverrides;

    @SerializedName("start_location")
    private final StartLocation startLocation;

    @SerializedName("trip_style")
    private final String tripStyle;

    @SerializedName("pace")
    private final String pace;

    @SerializedName("destinations")
    private final List<Destination> destinations;

    public GenerateItineraryRequest(@NonNull String title, @NonNull String startDate,
                                    @NonNull String endDate, @NonNull String defaultDayStartTime,
                                    @NonNull String defaultDayEndTime,
                                    @NonNull List<DayOverride> dayOverrides,
                                    @NonNull StartLocation startLocation,
                                    @NonNull String tripStyle, @NonNull String pace,
                                    @NonNull List<Destination> destinations) {
        this.title = title;
        this.startDate = startDate;
        this.endDate = endDate;
        this.defaultDayStartTime = defaultDayStartTime;
        this.defaultDayEndTime = defaultDayEndTime;
        this.dayOverrides = new ArrayList<>(dayOverrides);
        this.startLocation = startLocation;
        this.tripStyle = tripStyle;
        this.pace = pace;
        this.destinations = new ArrayList<>(destinations);
    }

    @NonNull
    public String getTitle() {
        return title;
    }

    @NonNull
    public String getStartDate() {
        return startDate;
    }

    @NonNull
    public String getEndDate() {
        return endDate;
    }

    @NonNull
    public List<DayOverride> getDayOverrides() {
        return dayOverrides;
    }

    @NonNull
    public List<Destination> getDestinations() {
        return destinations;
    }

    /** Different hours on one date of the trip. */
    public static final class DayOverride {
        @SerializedName("date")
        private final String date;

        @SerializedName("day_start_time")
        private final String dayStartTime;

        @SerializedName("day_end_time")
        private final String dayEndTime;

        public DayOverride(@NonNull String date, @NonNull String dayStartTime,
                           @NonNull String dayEndTime) {
            this.date = date;
            this.dayStartTime = dayStartTime;
            this.dayEndTime = dayEndTime;
        }

        @NonNull
        public String getDate() {
            return date;
        }
    }

    /** The trip's start point: a map pin with the user's label. */
    public static final class StartLocation {
        @SerializedName("label")
        private final String label;

        @SerializedName("latitude")
        private final double latitude;

        @SerializedName("longitude")
        private final double longitude;

        public StartLocation(@NonNull String label, double latitude, double longitude) {
            this.label = label;
            this.latitude = latitude;
            this.longitude = longitude;
        }
    }

    /** One selected destination with its priority. */
    public static final class Destination {
        @SerializedName("destination_id")
        private final long destinationId;

        @SerializedName("priority")
        private final String priority;

        public Destination(long destinationId, boolean high) {
            this.destinationId = destinationId;
            this.priority = high ? ItineraryResponse.PRIORITY_HIGH
                    : ItineraryResponse.PRIORITY_NORMAL;
        }

        public long getDestinationId() {
            return destinationId;
        }

        @NonNull
        public String getPriority() {
            return priority;
        }
    }
}
