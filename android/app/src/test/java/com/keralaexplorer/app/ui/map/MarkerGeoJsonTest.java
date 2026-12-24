package com.keralaexplorer.app.ui.map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.keralaexplorer.app.data.model.DestinationMarker;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** GeoJSON for the clustered marker source (FR-030). Synthetic markers only. */
public class MarkerGeoJsonTest {

    @Test
    public void emptyList_isAnEmptyFeatureCollection() {
        JsonObject json = parse(MarkerGeoJson.featureCollection(Collections.emptyList()));
        assertEquals("FeatureCollection", json.get("type").getAsString());
        assertEquals(0, json.getAsJsonArray("features").size());
    }

    @Test
    public void features_useLongitudeFirst_andCarryIdNameCategory() {
        JsonObject json = parse(MarkerGeoJson.featureCollection(Arrays.asList(
                new DestinationMarker(7, "Synthetic \"A\"\\ \n", 9.5, 76.25, "TEST"),
                new DestinationMarker(8, "Synthetic B", 10.0, 77.0, null))));

        JsonArray features = json.getAsJsonArray("features");
        assertEquals(2, features.size());
        JsonObject first = features.get(0).getAsJsonObject();
        JsonArray coordinates = first.getAsJsonObject("geometry").getAsJsonArray("coordinates");
        assertEquals(76.25, coordinates.get(0).getAsDouble(), 1e-9);
        assertEquals(9.5, coordinates.get(1).getAsDouble(), 1e-9);
        JsonObject properties = first.getAsJsonObject("properties");
        assertEquals(7, properties.get(MapConfig.PROP_ID).getAsLong());
        assertEquals("Synthetic \"A\"\\ \n", properties.get(MapConfig.PROP_NAME).getAsString());
        assertEquals("TEST", properties.get(MapConfig.PROP_CATEGORY).getAsString());
        assertFalse(features.get(1).getAsJsonObject().getAsJsonObject("properties")
                .has(MapConfig.PROP_CATEGORY));
    }

    @Test
    public void unplaceableMarkers_areLeftOut() {
        JsonObject json = parse(MarkerGeoJson.featureCollection(Arrays.asList(
                new DestinationMarker(1, "No coordinates", null, null, null),
                new DestinationMarker(2, "Out of range", 95.0, 76.0, null),
                new DestinationMarker(0, "No id", 9.0, 76.0, null),
                new DestinationMarker(3, "Ok", 9.0, 76.0, null))));
        assertEquals(1, json.getAsJsonArray("features").size());
    }

    @Test
    public void controlCharactersAreEscaped() {
        assertEquals("\"a\\u0001b\"", MarkerGeoJson.string("a\u0001b"));
        assertTrue(MarkerGeoJson.string("കേരളം").contains("കേരളം"));
    }

    @Test
    public void clusteringConfiguration_matchesTheDesign() {
        // Points merge into clusters up to zoom 12; from 13 every destination is separate.
        assertEquals(12, MapConfig.CLUSTER_MAX_ZOOM);
        assertEquals(50, MapConfig.CLUSTER_RADIUS_PX);
        assertEquals("https://tiles.openfreemap.org/styles/liberty", MapConfig.STYLE_URL);
        assertEquals("https://www.openstreetmap.org/copyright", MapConfig.OSM_COPYRIGHT_URL);
    }

    private static JsonObject parse(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }
}
