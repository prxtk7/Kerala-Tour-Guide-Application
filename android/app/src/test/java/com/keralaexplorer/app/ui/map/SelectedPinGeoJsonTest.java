package com.keralaexplorer.app.ui.map;

import static org.junit.Assert.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.keralaexplorer.app.data.model.DestinationMarker;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** GeoJSON for the numbered pins of the trip selection. Synthetic markers only. */
public class SelectedPinGeoJsonTest {

    private static final List<DestinationMarker> MARKERS = Arrays.asList(
            new DestinationMarker(1, "Synthetic south", 8.5, 76.95, "TEST"),
            new DestinationMarker(2, "Synthetic central", 9.95, 76.25, "TEST"),
            new DestinationMarker(3, "Synthetic north", 12.3, 75.1, null),
            new DestinationMarker(4, "Synthetic hills", 10.1, 77.05, "TEST"),
            new DestinationMarker(5, "Synthetic coast", 11.25, 75.78, "TEST"));

    @Test
    public void emptySelection_hasNoPins() {
        assertEquals(0, features(Collections.emptyList(), MARKERS).size());
    }

    @Test
    public void noMarkersLoaded_hasNoPins() {
        assertEquals(0, features(Arrays.asList(1L, 2L), Collections.emptyList()).size());
    }

    @Test
    public void onlySelectedDestinations_getPins() {
        JsonArray features = features(Arrays.asList(4L, 2L), MARKERS);
        assertEquals(2, features.size());
        assertEquals(4, id(features, 0));
        assertEquals(2, id(features, 1));
    }

    @Test
    public void numbers_followTheSelectionOrder_notIdNameOrPosition() {
        // Added north, south, hills, central: neither ID, alphabetical nor geographic order.
        JsonArray features = features(Arrays.asList(3L, 1L, 4L, 2L), MARKERS);
        assertEquals(4, features.size());
        long[] ids = {3, 1, 4, 2};
        for (int i = 0; i < ids.length; i++) {
            assertEquals(ids[i], id(features, i));
            assertEquals(i + 1, sequence(features, i));
        }
    }

    @Test
    public void pins_sitAtTheDestinationsCoordinates_longitudeFirst() {
        JsonArray features = features(Arrays.asList(1L, 3L), MARKERS);
        JsonArray south = coordinates(features, 0);
        assertEquals(76.95, south.get(0).getAsDouble(), 1e-9);
        assertEquals(8.5, south.get(1).getAsDouble(), 1e-9);
        JsonArray north = coordinates(features, 1);
        assertEquals(75.1, north.get(0).getAsDouble(), 1e-9);
        assertEquals(12.3, north.get(1).getAsDouble(), 1e-9);
        assertEquals("Synthetic north", properties(features, 1)
                .get(MapConfig.PROP_NAME).getAsString());
    }

    @Test
    public void missingOrInvalidCoordinates_getNoPin_andTheOthersKeepTheirNumbers() {
        List<DestinationMarker> markers = new ArrayList<>(MARKERS);
        markers.add(new DestinationMarker(6, "No coordinates", null, null, null));
        markers.add(new DestinationMarker(7, "Out of range", 95.0, 76.0, null));
        markers.add(new DestinationMarker(8, "Not a number", Double.NaN, 76.0, null));
        // 99 is selected but not among the markers (for example no longer listed).
        JsonArray features = features(Arrays.asList(2L, 6L, 99L, 5L, 7L, 8L, 1L), markers);
        assertEquals(3, features.size());
        assertEquals(2, id(features, 0));
        assertEquals(1, sequence(features, 0));
        assertEquals(5, id(features, 1));
        assertEquals(4, sequence(features, 1));
        assertEquals(1, id(features, 2));
        assertEquals(7, sequence(features, 2));
    }

    @Test
    public void onlyUnplaceableSelections_giveAnEmptyCollection() {
        List<DestinationMarker> markers = Collections.singletonList(
                new DestinationMarker(6, "No coordinates", null, null, null));
        assertEquals(0, features(Arrays.asList(6L, 42L), markers).size());
    }

    @Test
    public void aFullSelectionOfTwenty_isNumberedOneToTwenty() {
        List<DestinationMarker> markers = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            long id = 100 + (19 - i);
            markers.add(new DestinationMarker(id, "Synthetic " + id, 8.5 + i * 0.2, 76.0, null));
            ids.add(id);
        }
        JsonArray features = features(ids, markers);
        assertEquals(20, features.size());
        for (int i = 0; i < 20; i++) {
            assertEquals(ids.get(i).longValue(), id(features, i));
            assertEquals(i + 1, sequence(features, i));
        }
    }

    @Test
    public void namesAreEscaped() {
        List<DestinationMarker> markers = Collections.singletonList(
                new DestinationMarker(9, "Synthetic \"Q\"\\ \n", 9.0, 76.0, null));
        assertEquals("Synthetic \"Q\"\\ \n", properties(features(
                Collections.singletonList(9L), markers), 0).get(MapConfig.PROP_NAME).getAsString());
    }

    private static JsonArray features(List<Long> ids, List<DestinationMarker> markers) {
        JsonObject json = JsonParser.parseString(SelectedPinGeoJson.featureCollection(ids, markers))
                .getAsJsonObject();
        assertEquals("FeatureCollection", json.get("type").getAsString());
        return json.getAsJsonArray("features");
    }

    private static JsonObject properties(JsonArray features, int index) {
        return features.get(index).getAsJsonObject().getAsJsonObject("properties");
    }

    private static JsonArray coordinates(JsonArray features, int index) {
        return features.get(index).getAsJsonObject().getAsJsonObject("geometry")
                .getAsJsonArray("coordinates");
    }

    private static long id(JsonArray features, int index) {
        return properties(features, index).get(MapConfig.PROP_ID).getAsLong();
    }

    private static int sequence(JsonArray features, int index) {
        return properties(features, index).get(MapConfig.PROP_SEQUENCE).getAsInt();
    }
}
