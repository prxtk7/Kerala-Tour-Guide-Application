package com.keralaexplorer.app.ui.map;

import androidx.annotation.NonNull;

import com.keralaexplorer.app.data.model.DestinationMarker;

import java.util.List;
import java.util.Locale;

/**
 * Builds the GeoJSON FeatureCollection for the map source from {@code /destinations/markers}
 * (FR-030). Coordinates are written longitude first, as GeoJSON requires.
 */
public final class MarkerGeoJson {

    private MarkerGeoJson() {
    }

    @NonNull
    public static String featureCollection(@NonNull List<DestinationMarker> markers) {
        StringBuilder json = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (DestinationMarker marker : markers) {
            if (!marker.isPlaceable()) {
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
                    .append(string(marker.getName()));
            if (marker.getPrimaryCategoryCode() != null) {
                json.append(",\"").append(MapConfig.PROP_CATEGORY).append("\":")
                        .append(string(marker.getPrimaryCategoryCode()));
            }
            json.append("}}");
        }
        return json.append("]}").toString();
    }

    @NonNull
    private static String number(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }

    /** JSON string literal with RFC 8259 escaping. */
    @NonNull
    static String string(@NonNull String value) {
        StringBuilder out = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        return out.append('"').toString();
    }
}
