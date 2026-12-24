package com.keralaexplorer.app.data.model;

import com.google.gson.Gson;

/**
 * Synthetic itinerary responses shaped like the M6 API ({@code ItineraryResponse} schema). The
 * destinations are invented ("Synthetic …") and are not catalogue records.
 */
public final class ItineraryJson {

    private ItineraryJson() {
    }

    /**
     * Two days, three scheduled stops and one unscheduled destination:
     * <ul>
     *   <li>day 1: stop 101 (high priority, waits for opening), stop 102 (planned 600 min,
     *       listed 720 min: the planner's limit), then a return leg (base camp);</li>
     *   <li>day 2: stop 103 with a user-set visit length of 45 min;</li>
     *   <li>unscheduled: stop 104, closed on all trip days.</li>
     * </ul>
     * Every leg is {@code ESTIMATED}; version 3.
     */
    public static final String ITINERARY = "{"
            + "\"id\":41,\"title\":\"Synthetic trip\",\"start_date\":\"2027-01-10\","
            + "\"end_date\":\"2027-01-11\","
            + "\"start_location\":{\"label\":\"Synthetic base\",\"latitude\":10.0,"
            + "\"longitude\":76.3},"
            + "\"trip_style\":\"BASE_CAMP\",\"pace\":\"MODERATE\","
            + "\"feasibility_status\":\"FEASIBLE_WITH_WARNINGS\",\"plan_note\":null,"
            + "\"algorithm_version\":\"synthetic\",\"version\":3,"
            + "\"totals\":{\"travel_minutes\":95,\"distance_meters\":42000,"
            + "\"scheduled_stops\":3,\"unscheduled_stops\":1,\"estimated_legs\":5},"
            + "\"days\":["
            + "{\"day_number\":1,\"date\":\"2027-01-10\",\"day_start_time\":\"09:00\","
            + "\"day_end_time\":\"18:00\","
            + "\"start_point\":{\"label\":\"Synthetic base\",\"latitude\":10.0,\"longitude\":76.3},"
            + "\"departure_time\":\"09:00\",\"finish_time\":\"17:30\","
            + "\"return_leg\":" + leg(30, 12000) + ",\"issues\":[],"
            + "\"stops\":["
            + stop(101, 1, destination(1, "Synthetic Fort A", 10.01, 76.31, 90, "CURATED",
                    "VERIFIED"), "HIGH", leg(20, 8000), "09:20", 10, "09:30", "11:00", 90, null,
                    "[{\"code\":\"WAITED_FOR_OPENING\",\"severity\":\"INFO\"},"
                            + "{\"code\":\"TRAVEL_TIME_ESTIMATED\",\"severity\":\"INFO\"}]")
            + ","
            + stop(102, 2, destination(2, "Synthetic Beach B", 10.05, 76.35, 720,
                    "CATEGORY_DEFAULT", "UNVERIFIED"), "NORMAL", leg(25, 10000), "11:25", 0,
                    "11:25", "21:25", 600, null,
                    "[{\"code\":\"HOURS_UNVERIFIED\",\"severity\":\"WARNING\"}]")
            + "]},"
            + "{\"day_number\":2,\"date\":\"2027-01-11\",\"day_start_time\":\"10:00\","
            + "\"day_end_time\":\"17:00\","
            + "\"start_point\":{\"label\":\"Synthetic base\",\"latitude\":10.0,\"longitude\":76.3},"
            + "\"departure_time\":\"10:00\",\"finish_time\":\"11:40\","
            + "\"return_leg\":" + leg(10, 6000) + ",\"issues\":[],"
            + "\"stops\":["
            + stop(103, 1, destination(3, "Synthetic Garden C", 10.02, 76.32, 60, "CURATED",
                    "ALWAYS_OPEN"), "NORMAL", leg(10, 6000), "10:10", 0, "10:10", "10:55", 45,
                    45, "[]")
            + "]}],"
            + "\"unscheduled\":[{\"stop_id\":104,\"destination\":"
            + destination(4, "Synthetic Museum D", 10.03, 76.33, 60, "CURATED", "VERIFIED")
            + ",\"priority\":\"NORMAL\",\"reason\":\"CLOSED_ON_ALL_TRIP_DAYS\"}],"
            + "\"created_at\":\"2027-01-02T10:00:00Z\",\"updated_at\":\"2027-01-02T10:00:00Z\"}";

    /** One page with one summary. */
    public static final String PAGE = "{\"items\":[{\"id\":41,\"title\":\"Synthetic trip\","
            + "\"start_date\":\"2027-01-10\",\"end_date\":\"2027-01-11\","
            + "\"trip_style\":\"BASE_CAMP\",\"feasibility_status\":\"FEASIBLE_WITH_WARNINGS\","
            + "\"scheduled_stops\":3,\"unscheduled_stops\":1,"
            + "\"updated_at\":\"2027-01-02T10:00:00Z\"}],"
            + "\"page\":1,\"page_size\":20,\"total_items\":1,\"total_pages\":1}";

    public static String leg(int minutes, int meters) {
        return "{\"travel_minutes\":" + minutes + ",\"drive_minutes\":" + (minutes - 5)
                + ",\"distance_meters\":" + meters + ",\"travel_duration_source\":\"ESTIMATED\"}";
    }

    public static String destination(long id, String name, double lat, double lon,
                                     int visitMinutes, String basis, String hours) {
        return "{\"id\":" + id + ",\"slug\":\"synthetic-" + id + "\",\"name\":\"" + name + "\","
                + "\"short_description\":\"Synthetic test destination.\","
                + "\"district\":{\"code\":\"SYNTHETIC\",\"name\":\"Synthetic district\"},\"category_codes\":[],"
                + "\"latitude\":" + lat + ",\"longitude\":" + lon + ","
                + "\"visit_minutes\":" + visitMinutes + ",\"visit_duration_basis\":\"" + basis
                + "\",\"opening_hours_status\":\"" + hours + "\",\"image_url\":null,"
                + "\"image_alt_text\":null,\"is_active\":true}";
    }

    public static String stop(long stopId, int sequence, String destination, String priority,
                              String leg, String arrival, int wait, String visitStart,
                              String departure, int visitMinutes, Integer override,
                              String issues) {
        return "{\"stop_id\":" + stopId + ",\"sequence_number\":" + sequence
                + ",\"destination\":" + destination + ",\"priority\":\"" + priority + "\","
                + "\"leg\":" + leg + ",\"arrival_time\":\"" + arrival + "\",\"wait_minutes\":"
                + wait + ",\"visit_start_time\":\"" + visitStart + "\",\"departure_time\":\""
                + departure + "\",\"visit_minutes\":" + visitMinutes
                + ",\"visit_minutes_override\":" + override + ",\"issues\":" + issues + "}";
    }

    public static ItineraryResponse parse(String json) {
        return new Gson().fromJson(json, ItineraryResponse.class);
    }

    public static ItineraryResponse itinerary() {
        return parse(ITINERARY);
    }
}
