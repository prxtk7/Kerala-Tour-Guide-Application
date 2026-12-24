package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.model.DestinationSummaryResponse;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.data.model.ScheduleUpdateRequest;
import com.keralaexplorer.app.ui.preferences.PreferencesForm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Unsaved schedule edits (FR-063; TECHNICAL_DESIGN §C9.6): reorder stops within a day, move a
 * stop to another day or to or from the unscheduled list, remove a stop, change a visit length
 * and change a day's hours. The draft keeps the layout the user chose; times are recalculated
 * only by the server, which never reorders the submitted layout. Saving sends the version the
 * draft was based on, so a newer itinerary is never overwritten (FR-067).
 */
public final class ScheduleDraft {

    /** User visit lengths accepted by the server (§C9.6). */
    public static final int MIN_VISIT_MINUTES = 10;
    public static final int MAX_VISIT_MINUTES = 600;

    /** One stop as the draft holds it. */
    public static final class Item {
        public final long stopId;
        @NonNull
        public final String name;
        public final boolean high;
        /** Planned visit length from the last saved version; 0 when unscheduled. */
        public final int plannedVisitMinutes;
        /** The saved user override, or {@code null}. */
        @Nullable
        public final Integer savedOverride;
        /** Planner reason for an unscheduled stop; {@code null} if scheduled or user-moved. */
        @Nullable
        public final String reason;

        Item(long stopId, @NonNull String name, boolean high, int plannedVisitMinutes,
             @Nullable Integer savedOverride, @Nullable String reason) {
            this.stopId = stopId;
            this.name = name;
            this.high = high;
            this.plannedVisitMinutes = plannedVisitMinutes;
            this.savedOverride = savedOverride;
            this.reason = reason;
        }
    }

    /** One day of the draft. */
    public static final class Day {
        public final int dayNumber;
        @NonNull
        public final String date;
        int startMinutes;
        int endMinutes;
        final List<Item> stops = new ArrayList<>();

        Day(int dayNumber, @NonNull String date, int startMinutes, int endMinutes) {
            this.dayNumber = dayNumber;
            this.date = date;
            this.startMinutes = startMinutes;
            this.endMinutes = endMinutes;
        }

        public int getStartMinutes() {
            return startMinutes;
        }

        public int getEndMinutes() {
            return endMinutes;
        }

        @NonNull
        public List<Item> getStops() {
            return Collections.unmodifiableList(stops);
        }
    }

    private final long itineraryId;
    private final int version;
    private final List<Day> days = new ArrayList<>();
    private final List<Item> unscheduled = new ArrayList<>();
    private final List<Item> removed = new ArrayList<>();
    /** Visit-length changes by stop: a value sets one, {@code null} returns to the plan's. */
    private final Map<Long, Integer> overrideChanges = new LinkedHashMap<>();
    @NonNull
    private final String original;

    private ScheduleDraft(long itineraryId, int version) {
        this.itineraryId = itineraryId;
        this.version = version;
        this.original = "";
    }

    private ScheduleDraft(@NonNull ScheduleDraft source) {
        this.itineraryId = source.itineraryId;
        this.version = source.version;
        this.original = source.original;
        for (Day day : source.days) {
            Day copy = new Day(day.dayNumber, day.date, day.startMinutes, day.endMinutes);
            copy.stops.addAll(day.stops);
            days.add(copy);
        }
        unscheduled.addAll(source.unscheduled);
        removed.addAll(source.removed);
        overrideChanges.putAll(source.overrideChanges);
    }

    private ScheduleDraft(long itineraryId, int version, @NonNull String original) {
        this.itineraryId = itineraryId;
        this.version = version;
        this.original = original;
    }

    /** A draft of the saved layout of {@code itinerary}. */
    @NonNull
    public static ScheduleDraft from(@NonNull ItineraryResponse itinerary) {
        ScheduleDraft draft = new ScheduleDraft(itinerary.getId(), itinerary.getVersion());
        draft.load(itinerary);
        ScheduleDraft result = new ScheduleDraft(itinerary.getId(), itinerary.getVersion(),
                draft.signature());
        result.load(itinerary);
        return result;
    }

    private void load(@NonNull ItineraryResponse itinerary) {
        for (ItineraryResponse.Day day : itinerary.getDays()) {
            Day draftDay = new Day(day.getDayNumber(), String.valueOf(day.getDate()),
                    PreferencesForm.parseClock(String.valueOf(day.getDayStartTime())),
                    PreferencesForm.parseClock(String.valueOf(day.getDayEndTime())));
            for (ItineraryResponse.Stop stop : day.getStops()) {
                draftDay.stops.add(new Item(stop.getStopId(), name(stop.getDestination()),
                        stop.isHighPriority(), stop.getVisitMinutes(),
                        stop.getVisitMinutesOverride(), null));
            }
            days.add(draftDay);
        }
        for (ItineraryResponse.Unscheduled item : itinerary.getUnscheduled()) {
            unscheduled.add(new Item(item.getStopId(), name(item.getDestination()),
                    item.isHighPriority(), 0, null, item.getReason()));
        }
    }

    @NonNull
    private static String name(@Nullable DestinationSummaryResponse destination) {
        return destination == null || destination.getName() == null ? "" : destination.getName();
    }

    @NonNull
    public ScheduleDraft copy() {
        return new ScheduleDraft(this);
    }

    public long getItineraryId() {
        return itineraryId;
    }

    /** The version the draft was based on. */
    public int getVersion() {
        return version;
    }

    @NonNull
    public List<Day> getDays() {
        return Collections.unmodifiableList(days);
    }

    @NonNull
    public List<Item> getUnscheduled() {
        return Collections.unmodifiableList(unscheduled);
    }

    @NonNull
    public List<Item> getRemoved() {
        return Collections.unmodifiableList(removed);
    }

    /** True when the draft differs from the saved itinerary. */
    public boolean isChanged() {
        return !signature().equals(original);
    }

    // ------------------------------------------------------------------ edits

    /** Moves a scheduled stop one place earlier in its day; {@code false} if already first. */
    public boolean moveUp(long stopId) {
        return shift(stopId, -1);
    }

    /** Moves a scheduled stop one place later in its day; {@code false} if already last. */
    public boolean moveDown(long stopId) {
        return shift(stopId, 1);
    }

    private boolean shift(long stopId, int delta) {
        for (Day day : days) {
            int index = indexOf(day.stops, stopId);
            if (index >= 0) {
                int target = index + delta;
                if (target < 0 || target >= day.stops.size()) {
                    return false;
                }
                Collections.swap(day.stops, index, target);
                return true;
            }
        }
        return false;
    }

    /**
     * Moves a stop (scheduled or unscheduled) to the end of day {@code dayNumber}; the user can
     * then reorder it. Returns {@code false} if nothing changed.
     */
    public boolean moveToDay(long stopId, int dayNumber) {
        Day target = day(dayNumber);
        if (target == null) {
            return false;
        }
        Day current = dayOf(stopId);
        if (current == target) {
            return false;
        }
        Item item = take(stopId);
        if (item == null) {
            return false;
        }
        target.stops.add(item);
        return true;
    }

    /** Moves a scheduled stop to the unscheduled list. */
    public boolean unschedule(long stopId) {
        if (dayOf(stopId) == null) {
            return false;
        }
        Item item = take(stopId);
        if (item == null) {
            return false;
        }
        unscheduled.add(new Item(item.stopId, item.name, item.high, item.plannedVisitMinutes,
                item.savedOverride, null));
        overrideChanges.remove(stopId);
        return true;
    }

    /** True unless removing {@code stopId} would leave the itinerary without stops. */
    public boolean canRemove(long stopId) {
        int remaining = unscheduled.size();
        for (Day day : days) {
            remaining += day.stops.size();
        }
        return contains(stopId) && remaining > 1;
    }

    /** Removes a stop from the itinerary when saved (it can be restored until then). */
    public boolean remove(long stopId) {
        if (!canRemove(stopId)) {
            return false;
        }
        Item item = take(stopId);
        if (item == null) {
            return false;
        }
        removed.add(item);
        overrideChanges.remove(stopId);
        return true;
    }

    /** Puts a removed stop back in the unscheduled list. */
    public boolean restore(long stopId) {
        int index = indexOf(removed, stopId);
        if (index < 0) {
            return false;
        }
        Item item = removed.remove(index);
        unscheduled.add(new Item(item.stopId, item.name, item.high, item.plannedVisitMinutes,
                item.savedOverride, item.reason));
        return true;
    }

    /**
     * Sets a scheduled stop's visit length ({@value #MIN_VISIT_MINUTES} –
     * {@value #MAX_VISIT_MINUTES} minutes), or with {@code null} returns it to the plan's
     * estimate.
     */
    public boolean setVisitMinutes(long stopId, @Nullable Integer minutes) {
        if (dayOf(stopId) == null) {
            return false;
        }
        if (minutes != null && (minutes < MIN_VISIT_MINUTES || minutes > MAX_VISIT_MINUTES)) {
            return false;
        }
        Item item = find(stopId);
        boolean unchanged = item != null && java.util.Objects.equals(item.savedOverride, minutes);
        if (unchanged) {
            overrideChanges.remove(stopId);
        } else {
            overrideChanges.put(stopId, minutes);
        }
        return true;
    }

    /** The visit length the user chose in this draft or before; {@code null} for the plan's. */
    @Nullable
    public Integer effectiveOverride(long stopId) {
        if (overrideChanges.containsKey(stopId)) {
            return overrideChanges.get(stopId);
        }
        Item item = find(stopId);
        return item == null ? null : item.savedOverride;
    }

    public boolean hasOverrideChange(long stopId) {
        return overrideChanges.containsKey(stopId);
    }

    /** Changes a day's hours; the window is checked before saving. */
    public boolean setDayWindow(int dayNumber, int startMinutes, int endMinutes) {
        Day day = day(dayNumber);
        if (day == null) {
            return false;
        }
        day.startMinutes = startMinutes;
        day.endMinutes = endMinutes;
        return true;
    }

    /** Day numbers whose hours are not 2 to 16 hours with the start before the end. */
    @NonNull
    public List<Integer> invalidDayWindows() {
        List<Integer> invalid = new ArrayList<>();
        for (Day day : days) {
            if (PreferencesForm.windowProblem(day.startMinutes, day.endMinutes) != null) {
                invalid.add(day.dayNumber);
            }
        }
        return invalid;
    }

    /** The {@code PUT /schedule} body for this draft. */
    @NonNull
    public ScheduleUpdateRequest toRequest() {
        List<ScheduleUpdateRequest.Day> body = new ArrayList<>();
        for (Day day : days) {
            List<Long> ids = new ArrayList<>();
            Map<String, Integer> overrides = new LinkedHashMap<>();
            for (Item item : day.stops) {
                ids.add(item.stopId);
                if (overrideChanges.containsKey(item.stopId)) {
                    overrides.put(Long.toString(item.stopId), overrideChanges.get(item.stopId));
                }
            }
            body.add(new ScheduleUpdateRequest.Day(day.dayNumber,
                    PreferencesForm.formatClock(day.startMinutes),
                    PreferencesForm.formatClock(day.endMinutes), ids, overrides));
        }
        return new ScheduleUpdateRequest(version, body, ids(unscheduled), ids(removed));
    }

    // ------------------------------------------------------------------ lookups

    @Nullable
    public Day dayOf(long stopId) {
        for (Day day : days) {
            if (indexOf(day.stops, stopId) >= 0) {
                return day;
            }
        }
        return null;
    }

    @Nullable
    public Day day(int dayNumber) {
        for (Day day : days) {
            if (day.dayNumber == dayNumber) {
                return day;
            }
        }
        return null;
    }

    @Nullable
    public Item find(long stopId) {
        for (Day day : days) {
            int index = indexOf(day.stops, stopId);
            if (index >= 0) {
                return day.stops.get(index);
            }
        }
        int index = indexOf(unscheduled, stopId);
        if (index >= 0) {
            return unscheduled.get(index);
        }
        index = indexOf(removed, stopId);
        return index >= 0 ? removed.get(index) : null;
    }

    private boolean contains(long stopId) {
        return dayOf(stopId) != null || indexOf(unscheduled, stopId) >= 0;
    }

    /** Removes a stop from its day or the unscheduled list (not from the removed list). */
    @Nullable
    private Item take(long stopId) {
        for (Day day : days) {
            int index = indexOf(day.stops, stopId);
            if (index >= 0) {
                return day.stops.remove(index);
            }
        }
        int index = indexOf(unscheduled, stopId);
        return index >= 0 ? unscheduled.remove(index) : null;
    }

    private static int indexOf(@NonNull List<Item> items, long stopId) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).stopId == stopId) {
                return i;
            }
        }
        return -1;
    }

    @NonNull
    private static List<Long> ids(@NonNull List<Item> items) {
        List<Long> ids = new ArrayList<>(items.size());
        for (Item item : items) {
            ids.add(item.stopId);
        }
        return ids;
    }

    /** A canonical description of the layout, for change detection. */
    @NonNull
    private String signature() {
        StringBuilder out = new StringBuilder();
        for (Day day : days) {
            out.append(day.dayNumber).append('@').append(day.startMinutes).append('-')
                    .append(day.endMinutes).append(':').append(ids(day.stops)).append(';');
        }
        out.append("u").append(ids(unscheduled)).append("r").append(ids(removed))
                .append("o").append(overrideChanges);
        return out.toString();
    }
}
