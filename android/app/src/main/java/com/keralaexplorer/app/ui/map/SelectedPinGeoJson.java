package com.keralaexplorer.app.ui.map;

import androidx.annotation.NonNull;

import com.keralaexplorer.app.data.model.DestinationMarker;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * GeoJSON for the numbered pins of the trip selection on the destination map (FR-040, FR-030).
 *
 * <p>A pin's number is the destination's position in the selection: the order of the "My
 * selection" list and of the destinations sent to the planner. The map is opened from the
 * catalogue, before any itinerary exists, so this is the only order available here; the planned
 * day and stop order is shown on the day map (FR-033).
 *
 * <p>Only selected destinations with usable coordinates get a pin. A selected destination that is
 * missing from the markers, or whose coordinates are missing or out of range, gets no pin and no
 * invented position; it keeps its number, so the numbers on the map always match the list.
 * Coordinates are written longitude first, as GeoJSON requires.
 */
public final class SelectedPinGeoJson {

    private SelectedPinGeoJson() {
    }

    @NonNull
    public static String featureCollection(@NonNull List<Long> selectedIds,
                                           @NonNull List<DestinationMarker> markers) {
        Map<Long, DestinationMarker> byId = new HashMap<>();
        for (DestinationMarker marker : markers) {
            if (!byId.containsKey(marker.getId())) {
                byId.put(marker.getId(), marker);
            }
        }
        StringBuilder json = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (int i = 0; i < selectedIds.size(); i++) {
            Long id = selectedIds.get(i);
            DestinationMarker marker = id == null ? null : byId.get(id);
            if (marker == null || !marker.isPlaceable()) {
                continue;
            }
            if (!first) {
                json.append(',');
            }
            first = false;
            json.append("{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
                    .append(number(marker.getLongitude())).append(',')
                    .append(number(marker.getLatitude())).append("]},\"properties\":{\"")
                    .append(MapConfig.PROP_ID).append("\":").append(marker.getId())
                    .append(",\"").append(MapConfig.PROP_NAME).append("\":")
                    .append(MarkerGeoJson.string(marker.getName()))
                    .append(",\"").append(MapConfig.PROP_SEQUENCE).append("\":").append(i + 1)
                    .append("}}");
        }
        return json.append("]}").toString();
    }

    @NonNull
    private static String number(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }
}
