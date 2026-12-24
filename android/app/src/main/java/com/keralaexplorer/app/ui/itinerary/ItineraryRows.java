package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.model.DestinationSummaryResponse;
import com.keralaexplorer.app.data.model.ItineraryResponse;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The rows of the itinerary day view (FR-052, FR-053, FR-061): a header with the heuristic-plan
 * notice (FR-056), the estimates banner and feasibility; then each day with its stops in visiting
 * order and its return leg; then the unscheduled destinations with their reasons.
 */
public final class ItineraryRows {

    public enum Type { HEADER, DAY, STOP, RETURN, DAY_EMPTY, UNSCHEDULED_HEADER, UNSCHEDULED }

    /** One row; only the fields of its type are set. */
    public static final class Row {
        @NonNull
        public final Type type;
        @Nullable
        public final ItineraryResponse.Day day;
        @Nullable
        public final ItineraryResponse.Stop stop;
        @Nullable
        public final ItineraryResponse.Unscheduled unscheduled;
        /** Where the leg starts: the day's start point or the previous stop's name. */
        @Nullable
        public final String from;
        /** {@code true} when {@link #from} is the previous stop rather than the start point. */
        public final boolean fromPreviousStop;
        /** Stable identity for the adapter. */
        public final long key;

        Row(@NonNull Type type, @Nullable ItineraryResponse.Day day,
            @Nullable ItineraryResponse.Stop stop, @Nullable ItineraryResponse.Unscheduled unscheduled,
            @Nullable String from, boolean fromPreviousStop, long key) {
            this.type = type;
            this.day = day;
            this.stop = stop;
            this.unscheduled = unscheduled;
            this.from = from;
            this.fromPreviousStop = fromPreviousStop;
            this.key = key;
        }
    }

    private ItineraryRows() {
    }

    @NonNull
    public static List<Row> build(@NonNull ItineraryResponse itinerary) {
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(Type.HEADER, null, null, null, null, false, -1));
        for (ItineraryResponse.Day day : itinerary.getDays()) {
            long dayKey = -1000L - day.getDayNumber();
            rows.add(new Row(Type.DAY, day, null, null, null, false, dayKey));
            String start = day.getStartPoint() == null ? "" : day.getStartPoint().getLabel();
            List<ItineraryResponse.Stop> stops = day.getStops();
            if (stops.isEmpty()) {
                rows.add(new Row(Type.DAY_EMPTY, day, null, null, null, false, dayKey - 100_000));
                continue;
            }
            String previous = start;
            boolean previousIsStop = false;
            for (ItineraryResponse.Stop stop : stops) {
                rows.add(new Row(Type.STOP, day, stop, null, previous, previousIsStop,
                        stop.getStopId()));
                previous = name(stop.getDestination());
                previousIsStop = true;
            }
            if (day.getReturnLeg() != null) {
                rows.add(new Row(Type.RETURN, day, null, null, start, false, dayKey - 200_000));
            }
        }
        List<ItineraryResponse.Unscheduled> unscheduled = itinerary.getUnscheduled();
        if (!unscheduled.isEmpty()) {
            rows.add(new Row(Type.UNSCHEDULED_HEADER, null, null, null, null, false, -2));
            for (ItineraryResponse.Unscheduled item : unscheduled) {
                rows.add(new Row(Type.UNSCHEDULED, null, null, item, null, false,
                        item.getStopId()));
            }
        }
        return Collections.unmodifiableList(rows);
    }

    @NonNull
    static String name(@Nullable DestinationSummaryResponse destination) {
        return destination == null || destination.getName() == null ? "" : destination.getName();
    }
}
