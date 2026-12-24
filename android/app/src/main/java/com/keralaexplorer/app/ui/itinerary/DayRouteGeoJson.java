package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.NonNull;

import com.google.gson.Gson;

import java.util.Locale;

/**
 * GeoJSON for the day map (FR-033): the start point ("S"), numbered stops in visiting order and
 * straight connector lines between consecutive points. The lines join coordinates only; they are
 * not road routes. Coordinates are written longitude first, as GeoJSON requires.
 */
public final class DayRouteGeoJson {

    public static final String PROP_LABEL = "label";
    public static final String PROP_KIND = "kind";
    public static final String KIND_START = "start";
    public static final String KIND_STOP = "stop";

    private static final Gson GSON = new Gson();

    private DayRouteGeoJson() {
    }

    /**
     * @param startLabel     marker text of the start point
     * @param lats           stop latitudes in visiting order
     * @param lons           stop longitudes in visiting order
     * @param returnToStart  adds a connector from the last stop back to the start (base camp)
     */
    @NonNull
    public static String build(@NonNull String startLabel, double startLat, double startLon,
                               @NonNull double[] lats, @NonNull double[] lons,
                               boolean returnToStart) {
        StringBuilder json = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        json.append("{\"type\":\"Feature\",\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
        json.append(point(startLat, startLon));
        int count = Math.min(lats.length, lons.length);
        for (int i = 0; i < count; i++) {
            json.append(',').append(point(lats[i], lons[i]));
        }
        if (returnToStart && count > 0) {
            json.append(',').append(point(startLat, startLon));
        }
        json.append("]},\"properties\":{}}");
        json.append(',').append(marker(startLat, startLon, startLabel, KIND_START));
        for (int i = 0; i < count; i++) {
            json.append(',').append(marker(lats[i], lons[i], Integer.toString(i + 1), KIND_STOP));
        }
        return json.append("]}").toString();
    }

    @NonNull
    private static String marker(double lat, double lon, @NonNull String label,
                                 @NonNull String kind) {
        return "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":"
                + point(lat, lon) + "},\"properties\":{\"" + PROP_LABEL + "\":" + GSON.toJson(label)
                + ",\"" + PROP_KIND + "\":\"" + kind + "\"}}";
    }

    @NonNull
    private static String point(double lat, double lon) {
        return String.format(Locale.ROOT, "[%.6f,%.6f]", lon, lat);
    }
}
