package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Body of {@code PUT /itineraries/{id}/schedule} (TECHNICAL_DESIGN §C9.6; FR-063): the whole
 * layout with the version it was based on. In {@code visit_minutes_overrides} an absent key keeps
 * a stop's existing override and an explicit {@code null} clears it, so the body must be written
 * with nulls kept (see {@code ItineraryRepository}).
 */
public final class ScheduleUpdateRequest {

    @SerializedName("version")
    private final int version;

    @SerializedName("days")
    private final List<Day> days;

    @SerializedName("unscheduled_stop_ids")
    private final List<Long> unscheduledStopIds;

    @SerializedName("removed_stop_ids")
    private final List<Long> removedStopIds;

    public ScheduleUpdateRequest(int version, @NonNull List<Day> days,
                                 @NonNull List<Long> unscheduledStopIds,
                                 @NonNull List<Long> removedStopIds) {
        this.version = version;
        this.days = new ArrayList<>(days);
        this.unscheduledStopIds = new ArrayList<>(unscheduledStopIds);
        this.removedStopIds = new ArrayList<>(removedStopIds);
    }

    public int getVersion() {
        return version;
    }

    @NonNull
    public List<Day> getDays() {
        return days;
    }

    @NonNull
    public List<Long> getUnscheduledStopIds() {
        return unscheduledStopIds;
    }

    @NonNull
    public List<Long> getRemovedStopIds() {
        return removedStopIds;
    }

    /** One day: its window, its stops in visiting order and any visit-length changes. */
    public static final class Day {
        @SerializedName("day_number")
        private final int dayNumber;

        @SerializedName("day_start_time")
        private final String dayStartTime;

        @SerializedName("day_end_time")
        private final String dayEndTime;

        @SerializedName("stop_ids")
        private final List<Long> stopIds;

        /** Keyed by stop ID as a string; {@code null} clears an override. */
        @SerializedName("visit_minutes_overrides")
        private final Map<String, Integer> visitMinutesOverrides;

        public Day(int dayNumber, @NonNull String dayStartTime, @NonNull String dayEndTime,
                   @NonNull List<Long> stopIds,
                   @NonNull Map<String, Integer> visitMinutesOverrides) {
            this.dayNumber = dayNumber;
            this.dayStartTime = dayStartTime;
            this.dayEndTime = dayEndTime;
            this.stopIds = new ArrayList<>(stopIds);
            this.visitMinutesOverrides = new LinkedHashMap<>(visitMinutesOverrides);
        }

        public int getDayNumber() {
            return dayNumber;
        }

        @NonNull
        public String getDayStartTime() {
            return dayStartTime;
        }

        @NonNull
        public String getDayEndTime() {
            return dayEndTime;
        }

        @NonNull
        public List<Long> getStopIds() {
            return stopIds;
        }

        @NonNull
        public Map<String, Integer> getVisitMinutesOverrides() {
            return visitMinutesOverrides;
        }

        @Nullable
        public Integer overrideFor(long stopId) {
            return visitMinutesOverrides.get(Long.toString(stopId));
        }
    }
}
