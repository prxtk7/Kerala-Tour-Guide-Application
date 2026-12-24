package com.keralaexplorer.app.ui.itinerary;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.DestinationSummaryResponse;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.databinding.ActivityDayMapBinding;
import com.keralaexplorer.app.ui.common.ScreenLayout;
import com.keralaexplorer.app.ui.map.MapConfig;

import org.maplibre.android.MapLibre;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.geometry.LatLngBounds;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.Style;
import org.maplibre.android.style.expressions.Expression;
import org.maplibre.android.style.layers.CircleLayer;
import org.maplibre.android.style.layers.LineLayer;
import org.maplibre.android.style.layers.Property;
import org.maplibre.android.style.layers.PropertyFactory;
import org.maplibre.android.style.layers.SymbolLayer;
import org.maplibre.android.style.sources.GeoJsonSource;

import java.util.List;

/**
 * One itinerary day on the map (FR-033; J-3 step 4): the start point "S", numbered stops in
 * visiting order and straight connector lines labelled as not being road routes, with the
 * OpenStreetMap credit (NFR-024). Everything it shows comes from the itinerary already loaded,
 * passed in the intent; the same order is listed as text below the map.
 */
public class DayMapActivity extends AppCompatActivity {

    static final String EXTRA_DAY = "com.keralaexplorer.app.extra.DAY_NUMBER";
    static final String EXTRA_START_LABEL = "com.keralaexplorer.app.extra.START_LABEL";
    static final String EXTRA_START_LAT = "com.keralaexplorer.app.extra.START_LAT";
    static final String EXTRA_START_LON = "com.keralaexplorer.app.extra.START_LON";
    static final String EXTRA_NAMES = "com.keralaexplorer.app.extra.STOP_NAMES";
    static final String EXTRA_LATS = "com.keralaexplorer.app.extra.STOP_LATS";
    static final String EXTRA_LONS = "com.keralaexplorer.app.extra.STOP_LONS";
    static final String EXTRA_RETURNS = "com.keralaexplorer.app.extra.RETURNS";

    private static final String SOURCE_ID = "day-route";
    private static final String LAYER_LINE = "day-route-line";
    private static final String LAYER_POINTS = "day-route-points";
    private static final String LAYER_LABELS = "day-route-labels";
    private static final int FIT_PADDING_DP = 64;
    private static final double SINGLE_POINT_ZOOM = 12.0;

    private ActivityDayMapBinding binding;
    private boolean styleLoaded;

    /** An intent with the day's points; stops without coordinates are left out. */
    @NonNull
    public static Intent intent(@NonNull Context context, @NonNull ItineraryResponse.Day day) {
        List<ItineraryResponse.Stop> stops = day.getStops();
        int n = 0;
        for (ItineraryResponse.Stop stop : stops) {
            if (hasCoordinates(stop.getDestination())) {
                n++;
            }
        }
        String[] names = new String[n];
        double[] lats = new double[n];
        double[] lons = new double[n];
        int i = 0;
        for (ItineraryResponse.Stop stop : stops) {
            DestinationSummaryResponse destination = stop.getDestination();
            if (destination != null && hasCoordinates(destination)) {
                names[i] = ItineraryRows.name(destination);
                lats[i] = destination.getLatitude();
                lons[i] = destination.getLongitude();
                i++;
            }
        }
        ItineraryResponse.Point start = day.getStartPoint();
        return new Intent(context, DayMapActivity.class)
                .putExtra(EXTRA_DAY, day.getDayNumber())
                .putExtra(EXTRA_START_LABEL, start == null ? "" : start.getLabel())
                .putExtra(EXTRA_START_LAT, start == null ? Double.NaN : start.getLatitude())
                .putExtra(EXTRA_START_LON, start == null ? Double.NaN : start.getLongitude())
                .putExtra(EXTRA_NAMES, names)
                .putExtra(EXTRA_LATS, lats)
                .putExtra(EXTRA_LONS, lons)
                .putExtra(EXTRA_RETURNS, day.getReturnLeg() != null);
    }

    private static boolean hasCoordinates(@Nullable DestinationSummaryResponse destination) {
        return destination != null && destination.getLatitude() != null
                && destination.getLongitude() != null;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MapLibre.getInstance(getApplicationContext());
        binding = ActivityDayMapBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        Intent intent = getIntent();
        int dayNumber = intent.getIntExtra(EXTRA_DAY, 1);
        String startLabel = intent.getStringExtra(EXTRA_START_LABEL);
        String[] names = intent.getStringArrayExtra(EXTRA_NAMES);
        double[] lats = intent.getDoubleArrayExtra(EXTRA_LATS);
        double[] lons = intent.getDoubleArrayExtra(EXTRA_LONS);
        if (names == null || lats == null || lons == null) {
            names = new String[0];
            lats = new double[0];
            lons = new double[0];
        }
        binding.toolbar.setTitle(getString(R.string.day_map_title, dayNumber));
        binding.mapView.setContentDescription(
                getResources().getQuantityString(R.plurals.day_map_description, names.length,
                        dayNumber, names.length));
        binding.legend.setText(legend(startLabel == null ? "" : startLabel, names));
        MapAttribution.setUpOsmCredit(this, binding.osmAttribution);

        binding.mapView.onCreate(savedInstanceState);
        binding.mapView.addOnDidFailLoadingMapListener(
                message -> binding.mapError.setVisibility(View.VISIBLE));
        double startLat = intent.getDoubleExtra(EXTRA_START_LAT, Double.NaN);
        double startLon = intent.getDoubleExtra(EXTRA_START_LON, Double.NaN);
        boolean returns = intent.getBooleanExtra(EXTRA_RETURNS, false);
        final double[] stopLats = lats;
        final double[] stopLons = lons;
        binding.mapView.getMapAsync(map -> onMapReady(map, startLat, startLon, stopLats, stopLons,
                returns));
    }

    @NonNull
    private String legend(@NonNull String startLabel, @NonNull String[] names) {
        StringBuilder text = new StringBuilder(getString(R.string.day_map_start, startLabel));
        for (int i = 0; i < names.length; i++) {
            text.append('\n').append(getString(R.string.day_map_stop, i + 1, names[i]));
        }
        return text.toString();
    }

    private void onMapReady(@NonNull MapLibreMap map, double startLat, double startLon,
                            @NonNull double[] lats, @NonNull double[] lons, boolean returns) {
        map.setMinZoomPreference(MapConfig.MIN_ZOOM);
        map.setMaxZoomPreference(MapConfig.MAX_ZOOM);
        map.getUiSettings().setRotateGesturesEnabled(false);
        MapAttribution.makeProviderAttributionAccessible(this, binding.mapView, map);
        boolean hasStart = !Double.isNaN(startLat) && !Double.isNaN(startLon);
        map.setStyle(new Style.Builder().fromUri(MapConfig.STYLE_URL), style -> {
            if (hasStart) {
                style.addSource(new GeoJsonSource(SOURCE_ID, DayRouteGeoJson.build(
                        getString(R.string.day_map_start_marker), startLat, startLon, lats, lons,
                        returns)));
                addLayers(style);
            }
            fitCamera(map, hasStart, startLat, startLon, lats, lons);
            styleLoaded = true;
        });
    }

    private void addLayers(@NonNull Style style) {
        int stopColor = ContextCompat.getColor(this, R.color.map_point);
        int startColor = ContextCompat.getColor(this, R.color.map_cluster);
        LineLayer line = new LineLayer(LAYER_LINE, SOURCE_ID);
        line.setFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")));
        // Dashed straight connectors: visiting order only, never a road route (FR-033).
        line.setProperties(
                PropertyFactory.lineColor(stopColor),
                PropertyFactory.lineWidth(3f),
                PropertyFactory.lineDasharray(new Float[] {2f, 2f}),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND));
        style.addLayer(line);

        CircleLayer points = new CircleLayer(LAYER_POINTS, SOURCE_ID);
        points.setFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point")));
        points.setProperties(
                PropertyFactory.circleColor(Expression.match(
                        Expression.get(DayRouteGeoJson.PROP_KIND),
                        Expression.literal(DayRouteGeoJson.KIND_START), Expression.color(startColor),
                        Expression.color(stopColor))),
                PropertyFactory.circleRadius(13f),
                PropertyFactory.circleStrokeColor(Color.WHITE),
                PropertyFactory.circleStrokeWidth(2f));
        style.addLayer(points);

        SymbolLayer labels = new SymbolLayer(LAYER_LABELS, SOURCE_ID);
        labels.setFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point")));
        labels.setProperties(
                PropertyFactory.textField(Expression.get(DayRouteGeoJson.PROP_LABEL)),
                PropertyFactory.textFont(MapConfig.LABEL_FONT),
                PropertyFactory.textSize(14f),
                PropertyFactory.textColor(Color.WHITE),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textIgnorePlacement(true));
        style.addLayer(labels);
    }

    private void fitCamera(@NonNull MapLibreMap map, boolean hasStart, double startLat,
                           double startLon, @NonNull double[] lats, @NonNull double[] lons) {
        LatLngBounds.Builder bounds = new LatLngBounds.Builder();
        int points = 0;
        if (hasStart) {
            bounds.include(new LatLng(startLat, startLon));
            points++;
        }
        for (int i = 0; i < lats.length; i++) {
            bounds.include(new LatLng(lats[i], lons[i]));
            points++;
        }
        if (points == 0) {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    new LatLng(MapConfig.KERALA_CENTER_LAT, MapConfig.KERALA_CENTER_LON),
                    MapConfig.INITIAL_ZOOM));
        } else if (points == 1) {
            LatLng only = hasStart ? new LatLng(startLat, startLon) : new LatLng(lats[0], lons[0]);
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(only, SINGLE_POINT_ZOOM));
        } else {
            int padding = Math.round(FIT_PADDING_DP * getResources().getDisplayMetrics().density);
            map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), padding));
        }
    }

    @VisibleForTesting
    boolean isStyleLoadedForTesting() {
        return styleLoaded;
    }

    @Override
    protected void onStart() {
        super.onStart();
        binding.mapView.onStart();
    }

    @Override
    protected void onResume() {
        super.onResume();
        binding.mapView.onResume();
    }

    @Override
    protected void onPause() {
        binding.mapView.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        binding.mapView.onStop();
        super.onStop();
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        binding.mapView.onLowMemory();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        binding.mapView.onSaveInstanceState(outState);
    }

    @Override
    protected void onDestroy() {
        binding.mapView.onDestroy();
        super.onDestroy();
    }
}
