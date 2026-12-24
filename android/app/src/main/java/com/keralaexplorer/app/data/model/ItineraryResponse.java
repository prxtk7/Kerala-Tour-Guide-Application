package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import java.util.Collections;
import java.util.List;

/**
 * The itinerary object returned by {@code POST /itineraries/generate}, {@code GET},
 * {@code PATCH} and {@code PUT /schedule} (TECHNICAL_DESIGN §C9.1). Unknown fields are ignored.
 * Clock times are IST wall-clock {@code HH:MM}; dates are {@code YYYY-MM-DD}.
 *
 * <p>Until Phase 6 every leg is {@link #SOURCE_ESTIMATED}: a straight-line estimate, never a
 * road-route duration.
 */
public final class ItineraryResponse {

    public static final String STYLE_BASE_CAMP = "BASE_CAMP";
    public static final String STYLE_TOURING = "TOURING";

    public static final String FEASIBLE = "FEASIBLE";
    public static final String FEASIBLE_WITH_WARNINGS = "FEASIBLE_WITH_WARNINGS";
    public static final String INFEASIBLE = "INFEASIBLE";

    public static final String PRIORITY_HIGH = "HIGH";
    public static final String PRIORITY_NORMAL = "NORMAL";

    public static final String SOURCE_ESTIMATED = "ESTIMATED";
    public static final String SOURCE_OSRM = "OSRM";

    public static final String SEVERITY_INFO = "INFO";
    public static final String SEVERITY_WARNING = "WARNING";
    public static final String SEVERITY_VIOLATION = "VIOLATION";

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

    @SerializedName("start_location")
    @Nullable
    private Point startLocation;

    @SerializedName("trip_style")
    @Nullable
    private String tripStyle;

    @SerializedName("pace")
    @Nullable
    private String pace;

    @SerializedName("feasibility_status")
    @Nullable
    private String feasibilityStatus;

    @SerializedName("plan_note")
    @Nullable
    private String planNote;

    @SerializedName("algorithm_version")
    @Nullable
    private String algorithmVersion;

    @SerializedName("version")
    private int version;

    @SerializedName("totals")
    @Nullable
    private Totals totals;

    @SerializedName("days")
    @Nullable
    private List<Day> days;

    @SerializedName("unscheduled")
    @Nullable
    private List<Unscheduled> unscheduled;

    @SerializedName("created_at")
    @Nullable
    private String createdAt;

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
    public Point getStartLocation() {
        return startLocation;
    }

    @Nullable
    public String getTripStyle() {
        return tripStyle;
    }

    @Nullable
    public String getPace() {
        return pace;
    }

    @Nullable
    public String getFeasibilityStatus() {
        return feasibilityStatus;
    }

    /** Server text; the app shows its own string resource for the heuristic statement. */
    @Nullable
    public String getPlanNote() {
        return planNote;
    }

    @Nullable
    public String getAlgorithmVersion() {
        return algorithmVersion;
    }

    /** Optimistic-lock version; send it back with {@code PUT /schedule}. */
    public int getVersion() {
        return version;
    }

    @Nullable
    public Totals getTotals() {
        return totals;
    }

    @NonNull
    public List<Day> getDays() {
        return days == null ? Collections.emptyList() : Collections.unmodifiableList(days);
    }

    @NonNull
    public List<Unscheduled> getUnscheduled() {
        return unscheduled == null ? Collections.emptyList()
                : Collections.unmodifiableList(unscheduled);
    }

    @Nullable
    public String getUpdatedAt() {
        return updatedAt;
    }

    /** True when any leg, including return legs, is an estimate. */
    public boolean hasEstimatedLegs() {
        if (totals != null && totals.estimatedLegs > 0) {
            return true;
        }
        for (Day day : getDays()) {
            if (day.returnLeg != null && day.returnLeg.isEstimated()) {
                return true;
            }
            for (Stop stop : day.getStops()) {
                if (stop.leg != null && stop.leg.isEstimated()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The minimum the app needs to show and edit the itinerary. */
    public boolean isUsable() {
        if (id <= 0 || version < 1 || days == null || unscheduled == null || startDate == null
                || endDate == null) {
            return false;
        }
        for (Day day : days) {
            if (day == null || !day.isUsable()) {
                return false;
            }
        }
        for (Unscheduled item : unscheduled) {
            if (item == null || item.stopId <= 0 || item.destination == null) {
                return false;
            }
        }
        return true;
    }

    /** A labelled point: the start location or a day's start point. */
    public static final class Point {
        @SerializedName("label")
        @Nullable
        private String label;

        @SerializedName("latitude")
        private double latitude;

        @SerializedName("longitude")
        private double longitude;

        @NonNull
        public String getLabel() {
            return label == null ? "" : label;
        }

        public double getLatitude() {
            return latitude;
        }

        public double getLongitude() {
            return longitude;
        }
    }

    /** Travel from the previous point. {@code null} values mean no route. */
    public static final class Leg {
        /** Planned (buffered) travel minutes. */
        @SerializedName("travel_minutes")
        @Nullable
        private Integer travelMinutes;

        @SerializedName("drive_minutes")
        @Nullable
        private Integer driveMinutes;

        @SerializedName("distance_meters")
        @Nullable
        private Integer distanceMeters;

        @SerializedName("travel_duration_source")
        @Nullable
        private String source;

        @Nullable
        public Integer getTravelMinutes() {
            return travelMinutes;
        }

        @Nullable
        public Integer getDistanceMeters() {
            return distanceMeters;
        }

        @Nullable
        public String getSource() {
            return source;
        }

        /**
         * True unless the leg is known to come from road routing. An unknown or missing source is
         * treated as an estimate, so nothing is ever presented as a road travel time by default.
         */
        public boolean isEstimated() {
            return !SOURCE_OSRM.equals(source);
        }

        public boolean hasRoute() {
            return travelMinutes != null;
        }
    }

    /** A data-quality note or a schedule problem. */
    public static final class Issue {
        @SerializedName("code")
        @Nullable
        private String code;

        @SerializedName("severity")
        @Nullable
        private String severity;

        @NonNull
        public String getCode() {
            return code == null ? "" : code;
        }

        @NonNull
        public String getSeverity() {
            return severity == null ? SEVERITY_INFO : severity;
        }
    }

    /** One scheduled visit. */
    public static final class Stop {
        @SerializedName("stop_id")
        private long stopId;

        @SerializedName("sequence_number")
        private int sequenceNumber;

        @SerializedName("destination")
        @Nullable
        private DestinationSummaryResponse destination;

        @SerializedName("priority")
        @Nullable
        private String priority;

        @SerializedName("leg")
        @Nullable
        private Leg leg;

        @SerializedName("arrival_time")
        @Nullable
        private String arrivalTime;

        @SerializedName("wait_minutes")
        private int waitMinutes;

        @SerializedName("visit_start_time")
        @Nullable
        private String visitStartTime;

        @SerializedName("departure_time")
        @Nullable
        private String departureTime;

        @SerializedName("visit_minutes")
        private int visitMinutes;

        @SerializedName("visit_minutes_override")
        @Nullable
        private Integer visitMinutesOverride;

        @SerializedName("issues")
        @Nullable
        private List<Issue> issues;

        public long getStopId() {
            return stopId;
        }

        public int getSequenceNumber() {
            return sequenceNumber;
        }

        @Nullable
        public DestinationSummaryResponse getDestination() {
            return destination;
        }

        public boolean isHighPriority() {
            return PRIORITY_HIGH.equals(priority);
        }

        @Nullable
        public String getPriority() {
            return priority;
        }

        @Nullable
        public Leg getLeg() {
            return leg;
        }

        @Nullable
        public String getArrivalTime() {
            return arrivalTime;
        }

        public int getWaitMinutes() {
            return waitMinutes;
        }

        @Nullable
        public String getVisitStartTime() {
            return visitStartTime;
        }

        @Nullable
        public String getDepartureTime() {
            return departureTime;
        }

        /** Planned visit length for this trip (pace-adjusted, capped or the user's override). */
        public int getVisitMinutes() {
            return visitMinutes;
        }

        /** The user's own visit length, or {@code null}. */
        @Nullable
        public Integer getVisitMinutesOverride() {
            return visitMinutesOverride;
        }

        @NonNull
        public List<Issue> getIssues() {
            return issues == null ? Collections.emptyList() : Collections.unmodifiableList(issues);
        }

        boolean isUsable() {
            return stopId > 0 && destination != null && destination.isUsable();
        }
    }

    /** One trip day. */
    public static final class Day {
        @SerializedName("day_number")
        private int dayNumber;

        @SerializedName("date")
        @Nullable
        private String date;

        @SerializedName("day_start_time")
        @Nullable
        private String dayStartTime;

        @SerializedName("day_end_time")
        @Nullable
        private String dayEndTime;

        @SerializedName("start_point")
        @Nullable
        private Point startPoint;

        @SerializedName("departure_time")
        @Nullable
        private String departureTime;

        @SerializedName("finish_time")
        @Nullable
        private String finishTime;

        @SerializedName("return_leg")
        @Nullable
        private Leg returnLeg;

        @SerializedName("issues")
        @Nullable
        private List<Issue> issues;

        @SerializedName("stops")
        @Nullable
        private List<Stop> stops;

        public int getDayNumber() {
            return dayNumber;
        }

        @Nullable
        public String getDate() {
            return date;
        }

        @Nullable
        public String getDayStartTime() {
            return dayStartTime;
        }

        @Nullable
        public String getDayEndTime() {
            return dayEndTime;
        }

        @Nullable
        public Point getStartPoint() {
            return startPoint;
        }

        @Nullable
        public String getDepartureTime() {
            return departureTime;
        }

        @Nullable
        public String getFinishTime() {
            return finishTime;
        }

        /** Back to the start point (base camp), or {@code null}. */
        @Nullable
        public Leg getReturnLeg() {
            return returnLeg;
        }

        @NonNull
        public List<Issue> getIssues() {
            return issues == null ? Collections.emptyList() : Collections.unmodifiableList(issues);
        }

        @NonNull
        public List<Stop> getStops() {
            return stops == null ? Collections.emptyList() : Collections.unmodifiableList(stops);
        }

        boolean isUsable() {
            if (dayNumber < 1 || date == null || dayStartTime == null || dayEndTime == null
                    || stops == null) {
                return false;
            }
            for (Stop stop : stops) {
                if (stop == null || !stop.isUsable()) {
                    return false;
                }
            }
            return true;
        }
    }

    /** A destination not in the schedule. */
    public static final class Unscheduled {
        @SerializedName("stop_id")
        private long stopId;

        @SerializedName("destination")
        @Nullable
        private DestinationSummaryResponse destination;

        @SerializedName("priority")
        @Nullable
        private String priority;

        @SerializedName("reason")
        @Nullable
        private String reason;

        public long getStopId() {
            return stopId;
        }

        @Nullable
        public DestinationSummaryResponse getDestination() {
            return destination;
        }

        public boolean isHighPriority() {
            return PRIORITY_HIGH.equals(priority);
        }

        /** The planner's reason, or {@code null} when the user moved the stop out. */
        @Nullable
        public String getReason() {
            return reason;
        }
    }

    /** Trip totals. */
    public static final class Totals {
        @SerializedName("travel_minutes")
        private int travelMinutes;

        @SerializedName("distance_meters")
        private int distanceMeters;

        @SerializedName("scheduled_stops")
        private int scheduledStops;

        @SerializedName("unscheduled_stops")
        private int unscheduledStops;

        @SerializedName("estimated_legs")
        private int estimatedLegs;

        public int getTravelMinutes() {
            return travelMinutes;
        }

        public int getDistanceMeters() {
            return distanceMeters;
        }

        public int getScheduledStops() {
            return scheduledStops;
        }

        public int getUnscheduledStops() {
            return unscheduledStops;
        }

        public int getEstimatedLegs() {
            return estimatedLegs;
        }
    }
}
