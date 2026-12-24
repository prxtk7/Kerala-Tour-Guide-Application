package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.model.GenerateItineraryRequest;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.data.model.Preferences;
import com.keralaexplorer.app.ui.preferences.PreferencesForm;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The itinerary request form (FR-050; TECHNICAL_DESIGN §C9.2): a mutable value with the same
 * checks the server makes, so most problems are shown before anything is sent. The server stays
 * authoritative; its {@code VALIDATION_ERROR} details are mapped back to {@link Problem}s.
 */
public final class ItineraryForm {

    /** Trip length limit (FR-050). */
    public static final int MAX_TRIP_DAYS = 14;
    /** How far ahead a trip may start (server rule, TECHNICAL_DESIGN §C9.2). */
    public static final int MAX_DAYS_AHEAD = 365;
    public static final int MAX_TITLE_LENGTH = 100;
    public static final int MAX_LABEL_LENGTH = 120;
    public static final int MAX_DESTINATIONS = 20;

    /** Service area of the start location (the server's Kerala bounding box). */
    public static final double MIN_LATITUDE = 8.0;
    public static final double MAX_LATITUDE = 13.0;
    public static final double MIN_LONGITUDE = 74.5;
    public static final double MAX_LONGITUDE = 77.6;

    /** A problem the user can fix on the form; each maps to one message. */
    public enum Problem {
        TITLE_MISSING,
        TITLE_TOO_LONG,
        START_IN_PAST,
        START_TOO_FAR,
        END_BEFORE_START,
        TRIP_TOO_LONG,
        DAY_WINDOW_INVALID,
        OVERRIDE_WINDOW_INVALID,
        START_LOCATION_MISSING,
        START_LABEL_MISSING,
        START_LABEL_TOO_LONG,
        OUTSIDE_SERVICE_AREA,
        NO_DESTINATIONS,
        TOO_MANY_DESTINATIONS,
        /** Server only: a destination is unknown, no longer listed or repeated. */
        DESTINATION_UNAVAILABLE
    }

    /** One selected destination and its priority. */
    public static final class Entry {
        public final long id;
        @NonNull
        public final String name;
        public final boolean high;

        Entry(long id, @NonNull String name, boolean high) {
            this.id = id;
            this.name = name;
            this.high = high;
        }
    }

    @NonNull
    private String title;
    @NonNull
    private LocalDate startDate;
    @NonNull
    private LocalDate endDate;
    private int dayStartMinutes;
    private int dayEndMinutes;
    @NonNull
    private final TreeMap<LocalDate, int[]> overrides = new TreeMap<>();
    @NonNull
    private String tripStyle = ItineraryResponse.STYLE_BASE_CAMP;
    @NonNull
    private String pace;
    @NonNull
    private String startLabel = "";
    @Nullable
    private Double startLatitude;
    @Nullable
    private Double startLongitude;
    @NonNull
    private final LinkedHashMap<Long, Entry> destinations = new LinkedHashMap<>();

    private ItineraryForm(@NonNull String title, @NonNull LocalDate startDate,
                          @NonNull LocalDate endDate, int dayStartMinutes, int dayEndMinutes,
                          @NonNull String pace) {
        this.title = title;
        this.startDate = startDate;
        this.endDate = endDate;
        this.dayStartMinutes = dayStartMinutes;
        this.dayEndMinutes = dayEndMinutes;
        this.pace = pace;
    }

    /**
     * A new form for a two-day trip starting tomorrow, with the pace and usual day from the
     * user's preferences (Phase 8: "request form pre-filled from preferences").
     */
    @NonNull
    public static ItineraryForm fromPreferences(@NonNull String title,
                                                @NonNull Preferences preferences,
                                                @NonNull LocalDate today) {
        LocalDate start = today.plusDays(1);
        String pace = Preferences.PACES.contains(preferences.getPace())
                ? preferences.getPace() : PreferencesForm.DEFAULT_PACE;
        int dayStart = Preferences.isClock(preferences.getDefaultDayStartTime())
                ? PreferencesForm.parseClock(preferences.getDefaultDayStartTime())
                : PreferencesForm.DEFAULT_START_MINUTES;
        int dayEnd = Preferences.isClock(preferences.getDefaultDayEndTime())
                ? PreferencesForm.parseClock(preferences.getDefaultDayEndTime())
                : PreferencesForm.DEFAULT_END_MINUTES;
        return new ItineraryForm(title, start, start.plusDays(1), dayStart, dayEnd, pace);
    }

    @NonNull
    public ItineraryForm copy() {
        ItineraryForm copy = new ItineraryForm(title, startDate, endDate, dayStartMinutes,
                dayEndMinutes, pace);
        for (Map.Entry<LocalDate, int[]> e : overrides.entrySet()) {
            copy.overrides.put(e.getKey(), e.getValue().clone());
        }
        copy.tripStyle = tripStyle;
        copy.startLabel = startLabel;
        copy.startLatitude = startLatitude;
        copy.startLongitude = startLongitude;
        copy.destinations.putAll(destinations);
        return copy;
    }

    // ------------------------------------------------------------------ fields

    @NonNull
    public String getTitle() {
        return title;
    }

    public void setTitle(@NonNull String title) {
        this.title = title;
    }

    @NonNull
    public LocalDate getStartDate() {
        return startDate;
    }

    @NonNull
    public LocalDate getEndDate() {
        return endDate;
    }

    /** Sets the dates; per-day hours outside the new range are dropped. */
    public void setDates(@NonNull LocalDate start, @NonNull LocalDate end) {
        startDate = start;
        endDate = end;
        overrides.keySet().removeIf(date -> date.isBefore(start) || date.isAfter(end));
    }

    /** Trip days from start to end inclusive; empty when the end is before the start. */
    @NonNull
    public List<LocalDate> tripDates() {
        List<LocalDate> dates = new ArrayList<>();
        if (endDate.isBefore(startDate)) {
            return dates;
        }
        long count = Math.min(ChronoUnit.DAYS.between(startDate, endDate) + 1, MAX_TRIP_DAYS + 1);
        for (int i = 0; i < count; i++) {
            dates.add(startDate.plusDays(i));
        }
        return dates;
    }

    public int getDayStartMinutes() {
        return dayStartMinutes;
    }

    public int getDayEndMinutes() {
        return dayEndMinutes;
    }

    public void setDayStartMinutes(int minutes) {
        dayStartMinutes = minutes;
    }

    public void setDayEndMinutes(int minutes) {
        dayEndMinutes = minutes;
    }

    /** Different hours on {@code date}, or {@code null} when it uses the usual day. */
    @Nullable
    public int[] getOverride(@NonNull LocalDate date) {
        int[] value = overrides.get(date);
        return value == null ? null : value.clone();
    }

    public void setOverride(@NonNull LocalDate date, int startMinutes, int endMinutes) {
        overrides.put(date, new int[] {startMinutes, endMinutes});
    }

    public void clearOverride(@NonNull LocalDate date) {
        overrides.remove(date);
    }

    @NonNull
    public String getTripStyle() {
        return tripStyle;
    }

    public void setTripStyle(@NonNull String tripStyle) {
        this.tripStyle = tripStyle;
    }

    @NonNull
    public String getPace() {
        return pace;
    }

    public void setPace(@NonNull String pace) {
        this.pace = pace;
    }

    @NonNull
    public String getStartLabel() {
        return startLabel;
    }

    public void setStartLabel(@NonNull String label) {
        startLabel = label;
    }

    public boolean hasStartLocation() {
        return startLatitude != null && startLongitude != null;
    }

    @Nullable
    public Double getStartLatitude() {
        return startLatitude;
    }

    @Nullable
    public Double getStartLongitude() {
        return startLongitude;
    }

    public void setStartLocation(double latitude, double longitude) {
        startLatitude = latitude;
        startLongitude = longitude;
    }

    /** Replaces the destinations, keeping the priority of those already present. */
    public void setDestinations(@NonNull List<Long> ids, @NonNull Map<Long, String> names) {
        LinkedHashMap<Long, Entry> next = new LinkedHashMap<>();
        for (Long id : ids) {
            String name = names.get(id);
            if (name == null) {
                continue; // no longer listed: it cannot be planned (DESTINATION_INACTIVE)
            }
            Entry old = destinations.get(id);
            next.put(id, new Entry(id, name, old != null && old.high));
        }
        destinations.clear();
        destinations.putAll(next);
    }

    public void setHighPriority(long id, boolean high) {
        Entry entry = destinations.get(id);
        if (entry != null) {
            destinations.put(id, new Entry(id, entry.name, high));
        }
    }

    @NonNull
    public List<Entry> getDestinations() {
        return Collections.unmodifiableList(new ArrayList<>(destinations.values()));
    }

    // ------------------------------------------------------------------ checks

    /** Every problem, in form order; empty when the form can be sent. */
    @NonNull
    public Set<Problem> problems(@NonNull LocalDate today) {
        Set<Problem> problems = EnumSet.noneOf(Problem.class);
        String trimmed = title.trim();
        if (trimmed.isEmpty()) {
            problems.add(Problem.TITLE_MISSING);
        } else if (trimmed.length() > MAX_TITLE_LENGTH) {
            problems.add(Problem.TITLE_TOO_LONG);
        }
        if (startDate.isBefore(today)) {
            problems.add(Problem.START_IN_PAST);
        } else if (startDate.isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
            problems.add(Problem.START_TOO_FAR);
        }
        if (endDate.isBefore(startDate)) {
            problems.add(Problem.END_BEFORE_START);
        } else if (ChronoUnit.DAYS.between(startDate, endDate) + 1 > MAX_TRIP_DAYS) {
            problems.add(Problem.TRIP_TOO_LONG);
        }
        if (PreferencesForm.windowProblem(dayStartMinutes, dayEndMinutes) != null) {
            problems.add(Problem.DAY_WINDOW_INVALID);
        }
        for (int[] window : overrides.values()) {
            if (PreferencesForm.windowProblem(window[0], window[1]) != null) {
                problems.add(Problem.OVERRIDE_WINDOW_INVALID);
            }
        }
        if (!hasStartLocation()) {
            problems.add(Problem.START_LOCATION_MISSING);
        } else if (!isInServiceArea(startLatitude, startLongitude)) {
            problems.add(Problem.OUTSIDE_SERVICE_AREA);
        }
        String label = startLabel.trim();
        if (label.isEmpty()) {
            problems.add(Problem.START_LABEL_MISSING);
        } else if (label.length() > MAX_LABEL_LENGTH) {
            problems.add(Problem.START_LABEL_TOO_LONG);
        }
        if (destinations.isEmpty()) {
            problems.add(Problem.NO_DESTINATIONS);
        } else if (destinations.size() > MAX_DESTINATIONS) {
            problems.add(Problem.TOO_MANY_DESTINATIONS);
        }
        return problems;
    }

    public static boolean isInServiceArea(double latitude, double longitude) {
        return latitude >= MIN_LATITUDE && latitude <= MAX_LATITUDE
                && longitude >= MIN_LONGITUDE && longitude <= MAX_LONGITUDE;
    }

    /**
     * Maps one server {@code VALIDATION_ERROR} detail to a form problem; {@code null} for codes
     * the form cannot show next to a field.
     */
    @Nullable
    public static Problem problemForServerCode(@Nullable String field, @NonNull String code) {
        switch (code) {
            case "START_DATE_IN_PAST":
                return Problem.START_IN_PAST;
            case "START_DATE_TOO_FAR":
                return Problem.START_TOO_FAR;
            case "END_BEFORE_START":
                return Problem.END_BEFORE_START;
            case "TRIP_TOO_LONG":
                return Problem.TRIP_TOO_LONG;
            case "INVALID_TIME_WINDOW":
                return field != null && field.startsWith("day_overrides")
                        ? Problem.OVERRIDE_WINDOW_INVALID : Problem.DAY_WINDOW_INVALID;
            case "OVERRIDE_OUTSIDE_RANGE":
            case "DUPLICATE_OVERRIDE":
                return Problem.OVERRIDE_WINDOW_INVALID;
            case "OUTSIDE_SERVICE_AREA":
                return Problem.OUTSIDE_SERVICE_AREA;
            case "TOO_MANY_DESTINATIONS":
                return Problem.TOO_MANY_DESTINATIONS;
            case "UNKNOWN_DESTINATION":
            case "DESTINATION_INACTIVE":
            case "DUPLICATE_DESTINATION":
                return Problem.DESTINATION_UNAVAILABLE;
            case "TOO_SHORT":
                return "destinations".equals(field) ? Problem.NO_DESTINATIONS : null;
            default:
                if (field == null) {
                    return null;
                }
                if (field.equals("title")) {
                    return Problem.TITLE_MISSING;
                }
                if (field.startsWith("start_location.label")) {
                    return Problem.START_LABEL_MISSING;
                }
                return null;
        }
    }

    /** The request body; call only when {@link #problems} is empty. */
    @NonNull
    public GenerateItineraryRequest toRequest() {
        if (startLatitude == null || startLongitude == null) {
            throw new IllegalStateException("no start location");
        }
        List<GenerateItineraryRequest.DayOverride> dayOverrides = new ArrayList<>();
        for (Map.Entry<LocalDate, int[]> e : overrides.entrySet()) {
            int[] window = e.getValue();
            if (window[0] == dayStartMinutes && window[1] == dayEndMinutes) {
                continue; // same as the usual day: nothing to override
            }
            dayOverrides.add(new GenerateItineraryRequest.DayOverride(e.getKey().toString(),
                    PreferencesForm.formatClock(window[0]), PreferencesForm.formatClock(window[1])));
        }
        List<GenerateItineraryRequest.Destination> requested = new ArrayList<>();
        for (Entry entry : destinations.values()) {
            requested.add(new GenerateItineraryRequest.Destination(entry.id, entry.high));
        }
        return new GenerateItineraryRequest(title.trim(), startDate.toString(),
                endDate.toString(), PreferencesForm.formatClock(dayStartMinutes),
                PreferencesForm.formatClock(dayEndMinutes), dayOverrides,
                new GenerateItineraryRequest.StartLocation(startLabel.trim(), startLatitude,
                        startLongitude),
                tripStyle, pace, requested);
    }
}
