package com.keralaexplorer.app.ui.itinerary;

import static org.junit.Assert.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

/** The day map's GeoJSON (FR-033): straight connectors in visiting order and labelled points. */
public class DayRouteGeoJsonTest {

    @Test
    public void baseCampDay_returnsToTheStart() {
        JsonObject json = JsonParser.parseString(DayRouteGeoJson.build("S", 10.0, 76.3,
                new double[] {10.1, 10.2}, new double[] {76.4, 76.5}, true)).getAsJsonObject();

        JsonArray features = json.getAsJsonArray("features");
        assertEquals(4, features.size());
        JsonArray line = features.get(0).getAsJsonObject().getAsJsonObject("geometry")
                .getAsJsonArray("coordinates");
        assertEquals(4, line.size());
        // GeoJSON is [longitude, latitude].
        assertEquals(76.3, line.get(0).getAsJsonArray().get(0).getAsDouble(), 1e-9);
        assertEquals(10.0, line.get(0).getAsJsonArray().get(1).getAsDouble(), 1e-9);
        assertEquals(line.get(0), line.get(3));
        JsonObject start = features.get(1).getAsJsonObject().getAsJsonObject("properties");
        assertEquals("S", start.get(DayRouteGeoJson.PROP_LABEL).getAsString());
        assertEquals(DayRouteGeoJson.KIND_START, start.get(DayRouteGeoJson.PROP_KIND).getAsString());
        JsonObject second = features.get(3).getAsJsonObject().getAsJsonObject("properties");
        assertEquals("2", second.get(DayRouteGeoJson.PROP_LABEL).getAsString());
        assertEquals(DayRouteGeoJson.KIND_STOP, second.get(DayRouteGeoJson.PROP_KIND).getAsString());
    }

    @Test
    public void touringDay_endsAtTheLastStop() {
        JsonObject json = JsonParser.parseString(DayRouteGeoJson.build("S", 10.0, 76.3,
                new double[] {10.1}, new double[] {76.4}, false)).getAsJsonObject();

        JsonArray line = json.getAsJsonArray("features").get(0).getAsJsonObject()
                .getAsJsonObject("geometry").getAsJsonArray("coordinates");
        assertEquals(2, line.size());
    }

    @Test
    public void labelWithQuotes_isEscaped() {
        JsonObject json = JsonParser.parseString(DayRouteGeoJson.build("A \"B\"", 10.0, 76.3,
                new double[0], new double[0], true)).getAsJsonObject();

        assertEquals("A \"B\"", json.getAsJsonArray("features").get(1).getAsJsonObject()
                .getAsJsonObject("properties").get(DayRouteGeoJson.PROP_LABEL).getAsString());
    }
}
