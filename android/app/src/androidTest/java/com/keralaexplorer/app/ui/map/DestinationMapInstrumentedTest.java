package com.keralaexplorer.app.ui.map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.network.LoopbackSocketFactoryAccess;
import com.keralaexplorer.app.ui.catalogue.DestinationDetailActivity;
import com.keralaexplorer.app.ui.theme.ThemeChecks;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.geojson.Feature;
import org.maplibre.geojson.Point;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.HttpUrl;

/**
 * M4 on the API 37 emulator: OpenStreetMap credit, empty and error states, clustering (AC-014
 * with 200 synthetic destinations), the marker card (FR-031) and the numbered pins of the trip
 * selection. Marker data comes from
 * MockWebServer; every destination is a synthetic placeholder (Q-19). Base-map tiles come from
 * OpenFreeMap, so the clustering and card tests need internet access on the emulator.
 */
@RunWith(AndroidJUnit4.class)
public class DestinationMapInstrumentedTest {

    private static final long TIMEOUT_MS = 20_000;
    private static final long STYLE_TIMEOUT_MS = 60_000;

    enum Mode { EMPTY, FAIL_ONCE, MANY, MANY_WITH_UNPLACED }

    private volatile Mode mode = Mode.EMPTY;
    private final AtomicInteger markerRequests = new AtomicInteger();
    private MockWebServer server;
    private AppContainer original;

    /** 200 synthetic points on a 20 × 10 grid inside Kerala's bounding box. */
    private static String manyMarkers() {
        StringBuilder items = new StringBuilder();
        int id = 1;
        for (int row = 0; row < 20; row++) {
            for (int col = 0; col < 10; col++) {
                if (items.length() > 0) {
                    items.append(',');
                }
                double lat = 8.6 + row * 0.2;
                double lon = 75.4 + col * 0.18;
                items.append(String.format(Locale.ROOT,
                        "{\"id\":%d,\"name\":\"Synthetic %d\",\"latitude\":%.4f,\"longitude\":%.4f,"
                                + "\"primary_category_code\":\"TEST\"}", id, id, lat, lon));
                id++;
            }
        }
        return "{\"items\":[" + items + "]}";
    }

    @Before
    public void setUp() throws Exception {
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @NonNull
            @Override
            public MockResponse dispatch(@NonNull RecordedRequest request) {
                String path = request.getUrl().encodedPath();
                switch (path) {
                    case "/api/v1/destinations/markers":
                        int n = markerRequests.incrementAndGet();
                        if (mode == Mode.FAIL_ONCE && n == 1) {
                            return json(503, "{\"error\":{\"code\":\"SERVICE_UNAVAILABLE\","
                                    + "\"message\":\"m\",\"details\":[],\"request_id\":\"r\"}}");
                        }
                        if (mode == Mode.EMPTY) {
                            return json(200, "{\"items\":[]}");
                        }
                        if (mode == Mode.FAIL_ONCE) {
                            return json(200, "{\"items\":[{\"id\":1,\"name\":\"Synthetic 1\","
                                    + "\"latitude\":9.9,\"longitude\":76.3,"
                                    + "\"primary_category_code\":\"TEST\"}]}");
                        }
                        if (mode == Mode.MANY_WITH_UNPLACED) {
                            String many = manyMarkers();
                            return json(200, many.substring(0, many.length() - 2)
                                    + ",{\"id\":" + UNPLACED_ID + ",\"name\":\"Synthetic no "
                                    + "coordinates\",\"latitude\":null,\"longitude\":null,"
                                    + "\"primary_category_code\":\"TEST\"}]}");
                        }
                        return json(200, manyMarkers());
                    case "/api/v1/categories":
                        return json(200, "[{\"code\":\"TEST\",\"name\":\"Test category\","
                                + "\"default_visit_minutes\":60,\"display_order\":1}]");
                    default:
                        if (path.startsWith("/api/v1/destinations/")) {
                            String id = path.substring("/api/v1/destinations/".length());
                            return json(200, "{\"id\":" + id + ",\"slug\":\"s\",\"name\":\"Synthetic "
                                    + id + "\",\"short_description\":null,\"district\":null,"
                                    + "\"primary_category\":null,\"category_codes\":[],"
                                    + "\"latitude\":9.0,\"longitude\":76.0,\"visit_minutes\":null,"
                                    + "\"visit_duration_basis\":null,\"opening_hours_status\":\"UNKNOWN\","
                                    + "\"image_url\":null,\"image_alt_text\":null,\"is_active\":true}");
                        }
                        return json(404, "{\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"m\","
                                + "\"details\":[],\"request_id\":\"r\"}}");
                }
            }
        });
        server.start(InetAddress.getLoopbackAddress(), 0);
        String baseUrl = new HttpUrl.Builder().scheme("http").host("10.0.2.2")
                .port(server.getPort()).encodedPath("/api/v1/").build().toString();
        original = AppContainer.get();
        AppContainer.replaceForTesting(new AppContainer(new MemoryTokenStore(), baseUrl,
                ApiClient.newClientBuilder()
                        .socketFactory(LoopbackSocketFactoryAccess.create(server.getPort()))
                        .build()));
    }

    @After
    public void tearDown() {
        AppContainer.replaceForTesting(original);
        server.close();
    }

    @Test
    public void openStreetMapCredit_isVisibleLinkedAndTouchable_withoutInteraction() {
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            TextView credit = activity.findViewById(R.id.osmAttribution);
            boolean[] visible = new boolean[1];
            Rect bounds = new Rect();
            onMain(() -> visible[0] = credit.isShown() && credit.getGlobalVisibleRect(bounds));
            assertTrue("credit must be on screen", visible[0]);
            assertEquals("© OpenStreetMap contributors", credit.getText().toString());
            assertTrue(credit.isClickable());
            assertTrue(String.valueOf(credit.getContentDescription()).contains("OpenStreetMap"));
            float minPx = 48 * activity.getResources().getDisplayMetrics().density;
            assertTrue("touch target ≥ 48 dp", credit.getHeight() >= minPx - 1);
            View map = activity.findViewById(R.id.mapView);
            Rect mapBounds = new Rect();
            onMain(() -> map.getGlobalVisibleRect(mapBounds));
            assertTrue("credit sits on the map", mapBounds.contains(bounds));

            // MapLibre's provider attribution button stays, with a 48 dp touch target (NFR-011).
            View[] info = new View[1];
            waitUntil(() -> {
                onMain(() -> info[0] = map.findViewWithTag("attrView"));
                return info[0] != null && info[0].isShown() && info[0].getHeight() > 0;
            }, TIMEOUT_MS);
            assertTrue(info[0].isClickable());
            assertTrue("provider attribution ≥ 48 dp", info[0].getHeight() >= minPx - 1
                    && info[0].getWidth() >= minPx - 1);
        }
    }

    /** FR-032 is deferred: the app declares no location permission (AC-015 holds trivially). */
    @Test
    public void appDeclaresNoLocationPermission() throws Exception {
        android.content.Context context =
                InstrumentationRegistry.getInstrumentation().getTargetContext();
        String[] requested = context.getPackageManager().getPackageInfo(context.getPackageName(),
                android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions;
        if (requested != null) {
            for (String permission : requested) {
                assertFalse(permission, permission.contains("LOCATION"));
            }
        }
    }

    @Test
    public void emptyCatalogue_showsAMessage_andKeepsTheMap() {
        mode = Mode.EMPTY;
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            waitUntil(() -> text(activity, R.id.statusText)
                    .equals(activity.getString(R.string.map_empty)), TIMEOUT_MS);
            assertEquals(View.VISIBLE, activity.findViewById(R.id.mapView).getVisibility());
            assertEquals(View.GONE, activity.findViewById(R.id.statusRetry).getVisibility());
        }
    }

    @Test
    public void markerError_showsRetry_andRetryLoads() {
        mode = Mode.FAIL_ONCE;
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            waitUntil(() -> text(activity, R.id.statusText)
                    .equals(activity.getString(R.string.error_service_unavailable)), TIMEOUT_MS);
            View retry = activity.findViewById(R.id.statusRetry);
            assertEquals(View.VISIBLE, retry.getVisibility());
            onMain(retry::performClick);
            waitUntil(() -> activity.findViewById(R.id.statusCard).getVisibility() == View.GONE
                    || text(activity, R.id.statusText)
                    .equals(activity.getString(R.string.map_style_failed)), TIMEOUT_MS);
            assertEquals(2, markerRequests.get());
        }
    }

    @Test
    public void manyDestinations_clusterWhenZoomedOut_andSeparateWhenZoomedIn() {
        mode = Mode.MANY;
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            waitUntil(activity::isStyleLoadedForTesting, STYLE_TIMEOUT_MS);
            MapLibreMap map = activity.getMapForTesting();
            assertNotNull(map);

            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    new LatLng(10.5, 76.3), 6.6)));
            waitUntil(() -> rendered(activity, map, MapConfig.LAYER_CLUSTERS) > 0, TIMEOUT_MS);
            assertTrue("zoomed out: fewer clusters than destinations",
                    rendered(activity, map, MapConfig.LAYER_CLUSTERS) < 200);

            // Synthetic destination 1 is at (8.6, 75.4); zoomed in it is drawn on its own.
            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    new LatLng(8.6, 75.4), 15)));
            waitUntil(() -> rendered(activity, map, MapConfig.LAYER_POINTS) > 0, TIMEOUT_MS);
            assertEquals(0, rendered(activity, map, MapConfig.LAYER_CLUSTERS));
        }
    }

    @Test
    public void tappingADestination_showsItsCard_andTheCardOpensDetails() {
        mode = Mode.MANY;
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            waitUntil(activity::isStyleLoadedForTesting, STYLE_TIMEOUT_MS);
            MapLibreMap map = activity.getMapForTesting();
            LatLng first = new LatLng(8.6, 75.4);
            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(first, 15)));
            waitUntil(() -> rendered(activity, map, MapConfig.LAYER_POINTS) > 0, TIMEOUT_MS);

            boolean[] handled = new boolean[1];
            onMain(() -> handled[0] = activity.handleMapClick(first));
            assertTrue(handled[0]);
            waitUntil(() -> activity.findViewById(R.id.markerCard).getVisibility() == View.VISIBLE,
                    TIMEOUT_MS);
            assertEquals("Synthetic 1", text(activity, R.id.markerName));
            waitUntil(() -> text(activity, R.id.markerCategory).equals("Test category"), TIMEOUT_MS);

            onMain(() -> activity.findViewById(R.id.markerCard).performClick());
            DestinationDetailActivity detail = waitForActivity(DestinationDetailActivity.class);
            waitUntil(() -> text(detail, R.id.name).equals("Synthetic 1"), TIMEOUT_MS);
        }
    }

    // --- Numbered pins of the trip selection -------------------------------------------------

    /** Synthetic destination without coordinates, served in MANY_WITH_UNPLACED mode. */
    private static final long UNPLACED_ID = 201;

    /** Grid position of synthetic destination {@code id} (see {@link #manyMarkers()}). */
    @NonNull
    private static LatLng gridPosition(long id) {
        int index = (int) id - 1;
        return new LatLng(8.6 + (index / 10) * 0.2, 75.4 + (index % 10) * 0.18);
    }

    /**
     * Selection used by the pin tests, in the order it is made: central (105), far south (1),
     * one without coordinates, far north (191), east (60). Pins: 105→1, 1→2, 191→4, 60→5.
     */
    private static final long[] PIN_SELECTION = {105, 1, UNPLACED_ID, 191, 60};

    private static void select(long... ids) {
        for (long id : ids) {
            AppContainer.get().getSelectionStore().add(id);
        }
    }

    @Test
    public void selectedDestinations_showNumberedPins_inSelectionOrder_overTheClusters() {
        mode = Mode.MANY_WITH_UNPLACED;
        select(PIN_SELECTION);
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            waitUntil(activity::isStyleLoadedForTesting, STYLE_TIMEOUT_MS);
            MapLibreMap map = activity.getMapForTesting();
            assertNotNull(map);
            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    new LatLng(10.5, 76.3), 6.6)));
            waitUntil(() -> pins(activity, map).size() == 4
                    && rendered(activity, map, MapConfig.LAYER_CLUSTERS) > 0, TIMEOUT_MS);

            // The green clusters stay: fewer clusters than destinations, with their counts.
            assertTrue(rendered(activity, map, MapConfig.LAYER_CLUSTERS) < 200);
            assertTrue(rendered(activity, map, MapConfig.LAYER_CLUSTER_COUNT) > 0);

            // Only the selected destinations with coordinates, numbered by selection position.
            Map<Long, Integer> expected = new HashMap<>();
            expected.put(105L, 1);
            expected.put(1L, 2);
            expected.put(191L, 4);
            expected.put(60L, 5);
            assertEquals(expected, pins(activity, map));
            assertEquals("selection count unchanged in the toolbar", 5,
                    AppContainer.get().getSelectionStore().size());

            // Each pin is at its destination: its geometry, and its head above that point.
            for (long id : expected.keySet()) {
                LatLng position = gridPosition(id);
                Feature pin = pinAt(activity, map, headOf(activity, map, position));
                assertNotNull("pin for " + id, pin);
                assertEquals(id, pin.getNumberProperty(MapConfig.PROP_ID).longValue());
                // Rendered geometry is tile-quantised (metres); exact values: SelectedPinGeoJsonTest.
                Point point = (Point) pin.geometry();
                assertEquals(position.getLatitude(), point.latitude(), 1e-3);
                assertEquals(position.getLongitude(), point.longitude(), 1e-3);
            }
        }
    }

    /**
     * Pixels of the rendered map: each number is drawn in white inside the red head of its pin.
     * Needs the emulator's GL renderer to deliver frames (map snapshot).
     */
    @Test
    public void pinNumbers_areDrawnInWhite_insideTheRedPinHeads() {
        mode = Mode.MANY_WITH_UNPLACED;
        select(PIN_SELECTION);
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            waitUntil(activity::isStyleLoadedForTesting, STYLE_TIMEOUT_MS);
            MapLibreMap map = activity.getMapForTesting();
            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    new LatLng(10.5, 76.3), 6.6)));
            waitUntil(() -> pins(activity, map).size() == 4, TIMEOUT_MS);

            // After the symbol fade-in, so the colours are final.
            sleep(1000);
            Bitmap snapshot = snapshot(map);
            saveShot("map_selected_pins", snapshot);
            int pinColor = activity.getColor(R.color.map_selected_pin);
            for (long id : pins(activity, map).keySet()) {
                PointF head = headOf(activity, map, gridPosition(id));
                assertHeadHasNumber(activity, snapshot, head, pinColor, "pin " + id);
            }
        }
    }

    @Test
    public void tappingAPin_showsThatDestinationsCard() {
        mode = Mode.MANY_WITH_UNPLACED;
        select(PIN_SELECTION);
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            waitUntil(activity::isStyleLoadedForTesting, STYLE_TIMEOUT_MS);
            MapLibreMap map = activity.getMapForTesting();
            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    new LatLng(10.5, 76.3), 6.6)));
            waitUntil(() -> pins(activity, map).size() == 4, TIMEOUT_MS);

            for (long id : new long[] {191, 105}) {
                PointF head = headOf(activity, map, gridPosition(id));
                LatLng[] tapped = new LatLng[1];
                onMain(() -> tapped[0] = map.getProjection().fromScreenLocation(head));
                boolean[] handled = new boolean[1];
                onMain(() -> handled[0] = activity.handleMapClick(tapped[0]));
                assertTrue(handled[0]);
                waitUntil(() -> activity.findViewById(R.id.markerCard).getVisibility()
                        == View.VISIBLE && text(activity, R.id.markerName)
                        .equals("Synthetic " + id), TIMEOUT_MS);
            }

            // Removing the shown destination from the card takes its pin away and renumbers.
            onMain(() -> activity.findViewById(R.id.markerSelectionButton).performClick());
            Map<Long, Integer> expected = new HashMap<>();
            expected.put(1L, 1);
            expected.put(191L, 3);
            expected.put(60L, 4);
            waitUntil(() -> expected.equals(pins(activity, map)), TIMEOUT_MS);
            assertEquals(4, AppContainer.get().getSelectionStore().size());
        }
    }

    @Test
    public void withPins_zoomAndPanStillWork_andPinsFollowTheirDestinations() {
        mode = Mode.MANY_WITH_UNPLACED;
        select(PIN_SELECTION);
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            waitUntil(activity::isStyleLoadedForTesting, STYLE_TIMEOUT_MS);
            MapLibreMap map = activity.getMapForTesting();
            boolean[] gestures = new boolean[1];
            onMain(() -> gestures[0] = map.getUiSettings().isZoomGesturesEnabled()
                    && map.getUiSettings().isScrollGesturesEnabled());
            assertTrue("zoom and pan gestures stay enabled", gestures[0]);

            // Zoomed in on the far south: clusters split, only pin 2 is on screen.
            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(gridPosition(1), 15)));
            waitUntil(() -> pins(activity, map).equals(Collections.singletonMap(1L, 2))
                    && rendered(activity, map, MapConfig.LAYER_POINTS) > 0, TIMEOUT_MS);
            assertEquals(0, rendered(activity, map, MapConfig.LAYER_CLUSTERS));
            assertNotNull(pinAt(activity, map, headOf(activity, map, gridPosition(1))));

            // Panned to the far north at the same zoom: only pin 4.
            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLng(gridPosition(191))));
            waitUntil(() -> pins(activity, map).equals(Collections.singletonMap(191L, 4)),
                    TIMEOUT_MS);
            assertNotNull(pinAt(activity, map, headOf(activity, map, gridPosition(191))));

            // Zoomed back out: every pin and the clusters again.
            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    new LatLng(10.5, 76.3), 6.6)));
            waitUntil(() -> pins(activity, map).size() == 4
                    && rendered(activity, map, MapConfig.LAYER_CLUSTERS) > 0, TIMEOUT_MS);
        }
    }

    @Test
    public void emptySelection_showsNoPins_andTheClusters() {
        mode = Mode.MANY_WITH_UNPLACED;
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            waitUntil(activity::isStyleLoadedForTesting, STYLE_TIMEOUT_MS);
            MapLibreMap map = activity.getMapForTesting();
            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    new LatLng(10.5, 76.3), 6.6)));
            waitUntil(() -> rendered(activity, map, MapConfig.LAYER_CLUSTERS) > 0, TIMEOUT_MS);
            assertEquals(0, rendered(activity, map, MapConfig.LAYER_SELECTED_PINS));
        }
    }

    @Test
    public void selectionWithoutCoordinates_showsNoPin_andTheMapKeepsWorking() {
        mode = Mode.MANY_WITH_UNPLACED;
        select(UNPLACED_ID);
        try (ActivityScenario<DestinationMapActivity> ignored = launch()) {
            DestinationMapActivity activity = waitForActivity(DestinationMapActivity.class);
            waitUntil(activity::isStyleLoadedForTesting, STYLE_TIMEOUT_MS);
            MapLibreMap map = activity.getMapForTesting();
            onMain(() -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    new LatLng(10.5, 76.3), 6.6)));
            waitUntil(() -> rendered(activity, map, MapConfig.LAYER_CLUSTERS) > 0, TIMEOUT_MS);
            assertEquals(0, rendered(activity, map, MapConfig.LAYER_SELECTED_PINS));
            assertFalse(activity.isFinishing());
            assertEquals(View.GONE, activity.findViewById(R.id.statusCard).getVisibility());
        }
    }

    /** Rendered pins on screen: destination ID to pin number. */
    @NonNull
    private static Map<Long, Integer> pins(@NonNull Activity activity, @NonNull MapLibreMap map) {
        Map<Long, Integer> result = new HashMap<>();
        onMain(() -> {
            View view = activity.findViewById(R.id.mapView);
            for (Feature pin : map.queryRenderedFeatures(
                    new RectF(0, 0, view.getWidth(), view.getHeight()),
                    MapConfig.LAYER_SELECTED_PINS)) {
                result.put(pin.getNumberProperty(MapConfig.PROP_ID).longValue(),
                        pin.getNumberProperty(MapConfig.PROP_SEQUENCE).intValue());
            }
        });
        return result;
    }

    /** Screen position of the centre of a pin's head for a destination at {@code position}. */
    @NonNull
    private static PointF headOf(@NonNull Activity activity, @NonNull MapLibreMap map,
                                 @NonNull LatLng position) {
        PointF[] screen = new PointF[1];
        onMain(() -> screen[0] = map.getProjection().toScreenLocation(position));
        float up = MapConfig.SELECTED_PIN_HEAD_FROM_TIP_DP
                * activity.getResources().getDisplayMetrics().density;
        return new PointF(screen[0].x, screen[0].y - up);
    }

    @Nullable
    private static Feature pinAt(@NonNull Activity activity, @NonNull MapLibreMap map,
                                 @NonNull PointF point) {
        Feature[] found = new Feature[1];
        onMain(() -> {
            List<Feature> pins = map.queryRenderedFeatures(point, MapConfig.LAYER_SELECTED_PINS);
            found[0] = pins.isEmpty() ? null : pins.get(0);
        });
        return found[0];
    }

    /**
     * A picture of the map. MapLibre delivers it with the next rendered frame, and an idle map
     * may not draw one, so each attempt also asks for a repaint.
     */
    @NonNull
    private static Bitmap snapshot(@NonNull MapLibreMap map) {
        Bitmap[] result = new Bitmap[1];
        for (int attempt = 0; attempt < 3 && result[0] == null; attempt++) {
            CountDownLatch done = new CountDownLatch(1);
            onMain(() -> {
                map.snapshot(bitmap -> {
                    result[0] = bitmap;
                    done.countDown();
                });
                map.triggerRepaint();
            });
            try {
                done.await(TIMEOUT_MS / 2, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail("interrupted");
            }
        }
        assertNotNull("map snapshot", result[0]);
        return result[0];
    }

    /**
     * The head is pin-coloured and holds white glyph pixels (the number) near its centre; the
     * white number on the pin colour reaches 4.5:1.
     */
    private static void assertHeadHasNumber(@NonNull Activity activity, @NonNull Bitmap snapshot,
                                            @NonNull PointF head, int pinColor,
                                            @NonNull String label) {
        float density = activity.getResources().getDisplayMetrics().density;
        int inner = Math.round(9 * density);
        int red = 0;
        int white = 0;
        for (int dy = -inner; dy <= inner; dy++) {
            for (int dx = -inner; dx <= inner; dx++) {
                if (dx * dx + dy * dy > inner * inner) {
                    continue;
                }
                int x = Math.round(head.x) + dx;
                int y = Math.round(head.y) + dy;
                if (x < 0 || y < 0 || x >= snapshot.getWidth() || y >= snapshot.getHeight()) {
                    continue;
                }
                int pixel = snapshot.getPixel(x, y);
                if (close(pixel, pinColor, 16)) {
                    red++;
                } else if (close(pixel, Color.WHITE, 60)) {
                    white++;
                }
            }
        }
        int area = (int) (Math.PI * inner * inner);
        assertTrue(label + ": head mostly pin colour (" + red + "/" + area + ")",
                red > area / 2);
        assertTrue(label + ": number drawn in white (" + white + " px)", white > 10 * density);
        assertTrue(label + ": number contrast", ThemeChecks.contrast(Color.WHITE, pinColor) >= 4.5);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean close(int a, int b, int tolerance) {
        return Math.abs(Color.red(a) - Color.red(b)) <= tolerance
                && Math.abs(Color.green(a) - Color.green(b)) <= tolerance
                && Math.abs(Color.blue(a) - Color.blue(b)) <= tolerance;
    }

    /** Saves a map snapshot beside the theme screenshots when the run has -e themeShots true. */
    private static void saveShot(@NonNull String name, @NonNull Bitmap bitmap) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("themeShots"))) {
            return;
        }
        File dir = InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getExternalFilesDir("theme-shots");
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            return;
        }
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (IOException ignored) {
            // A missing screenshot is not a test failure.
        }
    }

    private static int rendered(@NonNull Activity activity, @NonNull MapLibreMap map,
                                @NonNull String layer) {
        int[] count = new int[1];
        onMain(() -> {
            View view = activity.findViewById(R.id.mapView);
            count[0] = map.queryRenderedFeatures(
                    new RectF(0, 0, view.getWidth(), view.getHeight()), layer).size();
        });
        return count[0];
    }

    @NonNull
    private ActivityScenario<DestinationMapActivity> launch() {
        return ActivityScenario.launch(DestinationMapActivity.intent(
                InstrumentationRegistry.getInstrumentation().getTargetContext(), true));
    }

    @NonNull
    private static String text(@NonNull Activity activity, int id) {
        String[] value = new String[1];
        onMain(() -> value[0] = String.valueOf(((TextView) activity.findViewById(id)).getText()));
        return value[0];
    }

    @SuppressWarnings("unchecked")
    @NonNull
    private static <T extends Activity> T waitForActivity(@NonNull Class<T> type) {
        Object[] found = new Object[1];
        waitUntil(() -> {
            onMain(() -> {
                Collection<Activity> resumed = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED);
                found[0] = null;
                for (Activity activity : resumed) {
                    if (type.isInstance(activity)) {
                        found[0] = activity;
                    }
                }
            });
            return found[0] != null;
        }, TIMEOUT_MS);
        return (T) found[0];
    }

    private static void waitUntil(@NonNull BooleanSupplier condition, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        fail("condition not met within " + timeoutMs + " ms");
    }

    private static void onMain(@NonNull Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    private static MockResponse json(int code, String body) {
        return new MockResponse.Builder()
                .code(code)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    private static final class MemoryTokenStore implements TokenStore {
        @Nullable
        private StoredTokens tokens;

        @Nullable
        @Override
        public synchronized StoredTokens read() {
            return tokens;
        }

        @Override
        public synchronized void save(@NonNull StoredTokens tokens) {
            this.tokens = tokens;
        }

        @Override
        public synchronized void clear() {
            tokens = null;
        }
    }
}
