package com.keralaexplorer.app.ui.map;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.UnderlineSpan;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.lifecycle.ViewModelProvider;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.DestinationMarker;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.databinding.ActivityDestinationMapBinding;
import com.keralaexplorer.app.ui.catalogue.DestinationDetailActivity;
import com.keralaexplorer.app.ui.common.ErrorMessages;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;
import com.keralaexplorer.app.ui.common.ScreenLayout;
import com.keralaexplorer.app.ui.selection.SelectionActivity;
import com.keralaexplorer.app.ui.selection.SelectionUi;

import org.maplibre.android.MapLibre;
import org.maplibre.android.camera.CameraPosition;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.Style;
import org.maplibre.android.maps.UiSettings;
import org.maplibre.android.style.expressions.Expression;
import org.maplibre.android.style.layers.CircleLayer;
import org.maplibre.android.style.layers.Property;
import org.maplibre.android.style.layers.PropertyFactory;
import org.maplibre.android.style.layers.SymbolLayer;
import org.maplibre.android.style.sources.GeoJsonOptions;
import org.maplibre.android.style.sources.GeoJsonSource;
import org.maplibre.geojson.Feature;
import org.maplibre.geojson.Point;

import java.util.List;
import java.util.Map;

/**
 * Destination map (FR-030, FR-031): OpenFreeMap Liberty tiles rendered by MapLibre Native
 * (Q-05, Q-07), destinations from the app's own {@code /destinations/markers} as a clustered
 * GeoJSON source, a summary card per marker, and an always-visible linked OpenStreetMap credit
 * (NFR-024). The trip selection is drawn on top as red pins numbered in selection order
 * ({@link SelectedPinGeoJson}). No location permission is requested (FR-032 is not part of this
 * milestone).
 */
public class DestinationMapActivity extends AppCompatActivity {

    public static final String EXTRA_GUEST = "com.keralaexplorer.app.extra.MAP_GUEST";

    /** Touch slop around a tap when looking for markers, in dp. */
    private static final float TAP_SLOP_DP = 20f;

    /** Tag MapLibre Native 13.8 gives its attribution ("i") button. */
    private static final String MAPLIBRE_ATTRIBUTION_TAG = "attrView";
    /** Padding that brings the 21 dp attribution icon to a ≥ 48 dp touch target. */
    private static final float MAPLIBRE_ATTRIBUTION_PADDING_DP = 14f;

    private ActivityDestinationMapBinding binding;
    private DestinationMapViewModel viewModel;
    @Nullable
    private MapLibreMap map;
    @Nullable
    private Style style;
    private boolean styleFailed;
    @Nullable
    private MapMarkersState lastApplied;

    @NonNull
    public static Intent intent(@NonNull Context context, boolean guest) {
        return new Intent(context, DestinationMapActivity.class).putExtra(EXTRA_GUEST, guest);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // OpenFreeMap needs no API key (Q-07).
        MapLibre.getInstance(getApplicationContext());
        binding = ActivityDestinationMapBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        if (getIntent().getBooleanExtra(EXTRA_GUEST, false)) {
            binding.toolbar.setSubtitle(R.string.catalogue_guest_subtitle);
        }
        setUpAttribution();
        // Trip selection (FR-040): entry in the toolbar, add/remove on the marker card.
        binding.toolbar.inflateMenu(R.menu.menu_selection);
        binding.toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_selection) {
                startActivity(SelectionActivity.intent(this));
                return true;
            }
            return false;
        });
        updateSelectionMenu();

        viewModel = new ViewModelProvider(this).get(DestinationMapViewModel.class);
        binding.statusRetry.setOnClickListener(v -> retry());
        binding.markerCard.setOnClickListener(v -> openSelected());
        binding.markerSelectionButton.setOnClickListener(v -> toggleSelection());

        binding.mapView.onCreate(savedInstanceState);
        binding.mapView.addOnDidFailLoadingMapListener(message -> {
            styleFailed = true;
            renderStatus();
        });
        binding.mapView.getMapAsync(this::onMapReady);

        viewModel.getState().observe(this, state -> {
            applyMarkers(state);
            renderStatus();
        });
        viewModel.getSelectedId().observe(this, id -> renderCard());
        viewModel.getCategoryNames().observe(this, names -> renderCard());
        viewModel.startIfNeeded();
    }

    private void onMapReady(@NonNull MapLibreMap mapLibreMap) {
        map = mapLibreMap;
        // A fresh map starts at zoom 0; a restored one keeps the user's camera.
        boolean fresh = map.getCameraPosition().target == null
                || map.getCameraPosition().zoom < MapConfig.MIN_ZOOM;
        map.setMinZoomPreference(MapConfig.MIN_ZOOM);
        map.setMaxZoomPreference(MapConfig.MAX_ZOOM);
        map.getUiSettings().setRotateGesturesEnabled(false);
        // The provider attribution ("i") stays available; the OSM credit is shown separately.
        map.getUiSettings().setAttributionEnabled(true);
        makeProviderAttributionAccessible(map);
        if (fresh) {
            map.setCameraPosition(new CameraPosition.Builder()
                    .target(new LatLng(MapConfig.KERALA_CENTER_LAT, MapConfig.KERALA_CENTER_LON))
                    .zoom(MapConfig.INITIAL_ZOOM)
                    .build());
        }
        map.addOnMapClickListener(point -> handleMapClick(point));
        loadStyle();
    }

    private void loadStyle() {
        if (map == null) {
            return;
        }
        styleFailed = false;
        style = null;
        lastApplied = null;
        renderStatus();
        map.setStyle(new Style.Builder().fromUri(MapConfig.STYLE_URL), loaded -> {
            style = loaded;
            addMarkerLayers(loaded);
            MapMarkersState state = viewModel.getState().getValue();
            if (state != null) {
                applyMarkers(state);
            }
            renderStatus();
        });
    }

    /** Clustered source and three layers: clusters, cluster counts, single destinations. */
    private void addMarkerLayers(@NonNull Style loaded) {
        loaded.addSource(new GeoJsonSource(MapConfig.SOURCE_ID,
                MarkerGeoJson.featureCollection(java.util.Collections.emptyList()),
                new GeoJsonOptions()
                        .withCluster(true)
                        .withClusterRadius(MapConfig.CLUSTER_RADIUS_PX)
                        .withClusterMaxZoom(MapConfig.CLUSTER_MAX_ZOOM)));

        int clusterColor = ContextCompat.getColor(this, R.color.map_cluster);
        int pointColor = ContextCompat.getColor(this, R.color.map_point);

        CircleLayer clusters = new CircleLayer(MapConfig.LAYER_CLUSTERS, MapConfig.SOURCE_ID);
        clusters.setFilter(Expression.has("point_count"));
        clusters.setProperties(
                PropertyFactory.circleColor(clusterColor),
                PropertyFactory.circleRadius(Expression.step(Expression.get("point_count"),
                        Expression.literal(16f),
                        Expression.stop(10, 20f),
                        Expression.stop(50, 26f))),
                PropertyFactory.circleStrokeColor(Color.WHITE),
                PropertyFactory.circleStrokeWidth(2f));
        loaded.addLayer(clusters);

        SymbolLayer counts = new SymbolLayer(MapConfig.LAYER_CLUSTER_COUNT, MapConfig.SOURCE_ID);
        counts.setFilter(Expression.has("point_count"));
        counts.setProperties(
                PropertyFactory.textField(Expression.toString(Expression.get("point_count_abbreviated"))),
                PropertyFactory.textFont(MapConfig.LABEL_FONT),
                PropertyFactory.textSize(13f),
                PropertyFactory.textColor(Color.WHITE),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textIgnorePlacement(true));
        loaded.addLayer(counts);

        CircleLayer points = new CircleLayer(MapConfig.LAYER_POINTS, MapConfig.SOURCE_ID);
        points.setFilter(Expression.not(Expression.has("point_count")));
        points.setProperties(
                PropertyFactory.circleColor(pointColor),
                PropertyFactory.circleRadius(8f),
                PropertyFactory.circleStrokeColor(Color.WHITE),
                PropertyFactory.circleStrokeWidth(2f));
        loaded.addLayer(points);

        addSelectedPinLayer(loaded);
    }

    /**
     * Numbered pins of the trip selection, above the clusters and points: an unclustered source
     * and one symbol layer whose icon is the pin and whose text is the selection position, centred
     * in the pin's head. Pins may overlap each other, so none is hidden; lower pins are drawn over
     * higher ones, as their tips mark the positions.
     */
    private void addSelectedPinLayer(@NonNull Style loaded) {
        Bitmap pin = pinBitmap();
        if (pin != null) {
            loaded.addImage(MapConfig.SELECTED_PIN_IMAGE, pin);
        }
        loaded.addSource(new GeoJsonSource(MapConfig.SELECTED_SOURCE_ID,
                SelectedPinGeoJson.featureCollection(java.util.Collections.emptyList(),
                        java.util.Collections.emptyList())));
        SymbolLayer pins = new SymbolLayer(MapConfig.LAYER_SELECTED_PINS,
                MapConfig.SELECTED_SOURCE_ID);
        pins.setProperties(
                PropertyFactory.iconImage(MapConfig.SELECTED_PIN_IMAGE),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.textField(Expression.toString(
                        Expression.get(MapConfig.PROP_SEQUENCE))),
                PropertyFactory.textFont(MapConfig.LABEL_FONT),
                PropertyFactory.textSize(MapConfig.SELECTED_PIN_TEXT_SIZE),
                PropertyFactory.textColor(Color.WHITE),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_CENTER),
                PropertyFactory.textOffset(new Float[] {0f,
                        -MapConfig.SELECTED_PIN_HEAD_FROM_TIP_DP / MapConfig.SELECTED_PIN_TEXT_SIZE}),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.symbolZOrder(Property.SYMBOL_Z_ORDER_VIEWPORT_Y));
        loaded.addLayer(pins);
    }

    @Nullable
    private Bitmap pinBitmap() {
        Drawable drawable = ContextCompat.getDrawable(this, R.drawable.ic_map_selected_pin);
        if (drawable == null) {
            return null;
        }
        Bitmap bitmap = Bitmap.createBitmap(drawable.getIntrinsicWidth(),
                drawable.getIntrinsicHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
        drawable.draw(canvas);
        return bitmap;
    }

    /** Shows the current selection, in selection order, on the pin layer. */
    private void applySelectedPins() {
        if (style == null || !style.isFullyLoaded()) {
            return;
        }
        GeoJsonSource source = style.getSourceAs(MapConfig.SELECTED_SOURCE_ID);
        if (source == null) {
            return;
        }
        MapMarkersState state = viewModel.getState().getValue();
        List<DestinationMarker> markers = state == null
                ? java.util.Collections.emptyList() : state.getMarkers();
        source.setGeoJson(SelectedPinGeoJson.featureCollection(
                AppContainer.get().getSelectionStore().getIds(), markers));
    }

    private void applyMarkers(@NonNull MapMarkersState state) {
        if (style == null || !style.isFullyLoaded() || state == lastApplied) {
            return;
        }
        GeoJsonSource source = style.getSourceAs(MapConfig.SOURCE_ID);
        if (source == null) {
            return;
        }
        source.setGeoJson(MarkerGeoJson.featureCollection(state.getMarkers()));
        lastApplied = state;
        applySelectedPins();
        Long selected = viewModel.getSelectedId().getValue();
        if (selected != null && state.find(selected) == null) {
            viewModel.select(null);
        }
    }

    /**
     * Taps on a selected destination's pin or on a destination show its card; taps on clusters
     * zoom in; elsewhere hides the card.
     */
    @VisibleForTesting
    public boolean handleMapClick(@NonNull LatLng point) {
        if (map == null || style == null) {
            return false;
        }
        PointF screen = map.getProjection().toScreenLocation(point);
        float slop = TAP_SLOP_DP * getResources().getDisplayMetrics().density;
        RectF area = new RectF(screen.x - slop, screen.y - slop, screen.x + slop, screen.y + slop);

        // A pin stands above its destination, so it is looked for at the tapped point itself.
        List<Feature> pins = map.queryRenderedFeatures(screen, MapConfig.LAYER_SELECTED_PINS);
        if (pins.isEmpty()) {
            pins = map.queryRenderedFeatures(area, MapConfig.LAYER_SELECTED_PINS);
        }
        if (!pins.isEmpty()) {
            Number id = pins.get(0).getNumberProperty(MapConfig.PROP_ID);
            if (id != null) {
                viewModel.select(id.longValue());
                return true;
            }
        }

        List<Feature> destinations = map.queryRenderedFeatures(area, MapConfig.LAYER_POINTS);
        if (!destinations.isEmpty()) {
            Number id = destinations.get(0).getNumberProperty(MapConfig.PROP_ID);
            if (id != null) {
                viewModel.select(id.longValue());
                return true;
            }
        }
        List<Feature> clusters = map.queryRenderedFeatures(area, MapConfig.LAYER_CLUSTERS);
        if (!clusters.isEmpty()) {
            GeoJsonSource source = style.getSourceAs(MapConfig.SOURCE_ID);
            Feature cluster = clusters.get(0);
            if (source != null && cluster.geometry() instanceof Point) {
                Point center = (Point) cluster.geometry();
                double zoom = Math.max(map.getCameraPosition().zoom + 1,
                        source.getClusterExpansionZoom(cluster));
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(
                        new LatLng(center.latitude(), center.longitude()), zoom));
                return true;
            }
        }
        viewModel.select(null);
        return false;
    }

    private void renderStatus() {
        MapMarkersState state = viewModel.getState().getValue();
        String text = null;
        String hint = null;
        boolean progress = false;
        boolean retry = false;
        if (styleFailed) {
            text = getString(R.string.map_style_failed);
            retry = true;
        } else if (state != null) {
            switch (state.getStatus()) {
                case LOADING:
                    text = getString(R.string.map_loading);
                    progress = true;
                    break;
                case EMPTY:
                    text = getString(R.string.map_empty);
                    break;
                case ERROR:
                    AppError error = state.getError();
                    text = error == null ? getString(R.string.error_unexpected)
                            : ErrorMessages.describe(getResources(), error);
                    if (error != null && error.getKind() == AppError.Kind.UNREACHABLE
                            && LocalNetworkPermission.isMissing(this)) {
                        hint = getString(R.string.local_network_settings_hint);
                    }
                    retry = true;
                    break;
                case LOADED:
                default:
                    break;
            }
        }
        binding.statusCard.setVisibility(text == null ? View.GONE : View.VISIBLE);
        binding.statusText.setText(text);
        binding.statusProgress.setVisibility(progress ? View.VISIBLE : View.GONE);
        binding.statusHint.setText(hint);
        binding.statusHint.setVisibility(hint == null ? View.GONE : View.VISIBLE);
        binding.statusRetry.setVisibility(retry ? View.VISIBLE : View.GONE);
    }

    private void renderCard() {
        Long id = viewModel.getSelectedId().getValue();
        MapMarkersState state = viewModel.getState().getValue();
        DestinationMarker marker = id == null || state == null ? null : state.find(id);
        if (marker == null) {
            binding.markerCard.setVisibility(View.GONE);
            return;
        }
        binding.markerName.setText(marker.getName());
        Map<String, String> names = viewModel.getCategoryNames().getValue();
        String category = names == null || marker.getPrimaryCategoryCode() == null ? null
                : names.get(marker.getPrimaryCategoryCode());
        binding.markerCategory.setText(category);
        binding.markerCategory.setVisibility(category == null ? View.GONE : View.VISIBLE);
        SelectionUi.bindButton(binding.markerSelectionButton,
                AppContainer.get().getSelectionStore().contains(marker.getId()));
        binding.markerCard.setVisibility(View.VISIBLE);
    }

    private void toggleSelection() {
        Long id = viewModel.getSelectedId().getValue();
        MapMarkersState state = viewModel.getState().getValue();
        DestinationMarker marker = id == null || state == null ? null : state.find(id);
        if (marker == null) {
            return;
        }
        boolean selected = AppContainer.get().getSelectionStore().contains(marker.getId());
        SelectionUi.setSelected(binding.getRoot(), AppContainer.get().getSelectionStore(),
                marker.getId(), marker.getName(), !selected);
        updateSelectionMenu();
        applySelectedPins();
        renderCard();
    }

    private void updateSelectionMenu() {
        SelectionUi.bindToolbar(binding.toolbar, AppContainer.get().getSelectionStore().size());
    }

    private void openSelected() {
        Long id = viewModel.getSelectedId().getValue();
        MapMarkersState state = viewModel.getState().getValue();
        DestinationMarker marker = id == null || state == null ? null : state.find(id);
        if (marker != null) {
            startActivity(DestinationDetailActivity.intent(this, marker.getId(), marker.getName()));
        }
    }

    private void retry() {
        if (styleFailed || style == null) {
            loadStyle();
        }
        MapMarkersState state = viewModel.getState().getValue();
        if (state == null || state.getStatus() == MapMarkersState.Status.ERROR) {
            viewModel.retry();
        }
    }

    /** NFR-024: visible "© OpenStreetMap contributors", announced as a link, opens the page. */
    /**
     * MapLibre's "i" attribution button is 21 dp with the app's primary colour as tint, below the
     * 48 dp touch target and 3:1 non-text contrast of NFR-011 (Accessibility Test Framework,
     * M4 closeout). A dark tint and padding up to 48 dp fix both; the margins absorb the padding
     * so the icon stays where MapLibre placed it as far as possible.
     */
    private void makeProviderAttributionAccessible(@NonNull MapLibreMap mapLibreMap) {
        UiSettings ui = mapLibreMap.getUiSettings();
        ui.setAttributionTintColor(ContextCompat.getColor(this, R.color.map_attribution_text));
        View button = binding.mapView.findViewWithTag(MAPLIBRE_ATTRIBUTION_TAG);
        if (button == null) {
            return;
        }
        int pad = Math.round(MAPLIBRE_ATTRIBUTION_PADDING_DP
                * getResources().getDisplayMetrics().density);
        button.setPadding(pad, pad, pad, pad);
        ui.setAttributionMargins(Math.max(0, ui.getAttributionMarginLeft() - pad),
                Math.max(0, ui.getAttributionMarginTop() - pad),
                Math.max(0, ui.getAttributionMarginRight() - pad),
                Math.max(0, ui.getAttributionMarginBottom() - pad));
    }

    private void setUpAttribution() {
        SpannableString text = new SpannableString(getString(R.string.map_osm_attribution));
        text.setSpan(new UnderlineSpan(), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        binding.osmAttribution.setText(text);
        binding.osmAttribution.setOnClickListener(v -> openUrl(MapConfig.OSM_COPYRIGHT_URL));
        ViewCompat.setAccessibilityDelegate(binding.osmAttribution, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                                                          @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setRoleDescription(getString(R.string.map_link_role));
            }
        });
    }

    private void openUrl(@NonNull String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.detail_no_browser, Toast.LENGTH_SHORT).show();
        }
    }

    @VisibleForTesting
    @Nullable
    public MapLibreMap getMapForTesting() {
        return map;
    }

    @VisibleForTesting
    public boolean isStyleLoadedForTesting() {
        return style != null && style.isFullyLoaded() && lastApplied != null;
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
        // The selection may have changed on another screen.
        updateSelectionMenu();
        applySelectedPins();
        renderCard();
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
