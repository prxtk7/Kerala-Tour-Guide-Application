package com.keralaexplorer.app.ui.itinerary;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.databinding.ActivityLocationPickerBinding;
import com.keralaexplorer.app.ui.common.ScreenLayout;
import com.keralaexplorer.app.ui.map.MapConfig;

import org.maplibre.android.MapLibre;
import org.maplibre.android.camera.CameraPosition;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.Style;

/**
 * Chooses the itinerary start point on the map (FR-050): the map moves under a fixed centre pin
 * and the point is returned as {@link #EXTRA_LATITUDE} / {@link #EXTRA_LONGITUDE}. Points outside
 * the service area (Kerala) cannot be confirmed. No location permission is used (FR-032 is
 * deferred).
 */
public class LocationPickerActivity extends AppCompatActivity {

    public static final String EXTRA_LATITUDE = "com.keralaexplorer.app.extra.PICK_LAT";
    public static final String EXTRA_LONGITUDE = "com.keralaexplorer.app.extra.PICK_LON";
    private static final double POINT_ZOOM = 13.0;

    private ActivityLocationPickerBinding binding;
    @Nullable
    private MapLibreMap map;

    @NonNull
    public static Intent intent(@NonNull Context context, @Nullable Double latitude,
                                @Nullable Double longitude) {
        Intent intent = new Intent(context, LocationPickerActivity.class);
        if (latitude != null && longitude != null) {
            intent.putExtra(EXTRA_LATITUDE, latitude.doubleValue())
                    .putExtra(EXTRA_LONGITUDE, longitude.doubleValue());
        }
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MapLibre.getInstance(getApplicationContext());
        binding = ActivityLocationPickerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        MapAttribution.setUpOsmCredit(this, binding.osmAttribution);
        binding.confirmButton.setEnabled(false);
        binding.confirmButton.setOnClickListener(v -> confirm());

        binding.mapView.onCreate(savedInstanceState);
        binding.mapView.addOnDidFailLoadingMapListener(
                message -> binding.mapError.setVisibility(View.VISIBLE));
        binding.mapView.getMapAsync(this::onMapReady);
    }

    private void onMapReady(@NonNull MapLibreMap mapLibreMap) {
        map = mapLibreMap;
        boolean fresh = map.getCameraPosition().target == null
                || map.getCameraPosition().zoom < MapConfig.MIN_ZOOM;
        map.setMinZoomPreference(MapConfig.MIN_ZOOM);
        map.setMaxZoomPreference(MapConfig.MAX_ZOOM);
        map.getUiSettings().setRotateGesturesEnabled(false);
        MapAttribution.makeProviderAttributionAccessible(this, binding.mapView, map);
        // MapLibre replaces the layout's description with its own generic one; restore ours.
        binding.mapView.setContentDescription(getString(R.string.picker_description));
        if (fresh) {
            Intent intent = getIntent();
            boolean hasPoint = intent.hasExtra(EXTRA_LATITUDE) && intent.hasExtra(EXTRA_LONGITUDE);
            LatLng target = hasPoint
                    ? new LatLng(intent.getDoubleExtra(EXTRA_LATITUDE, MapConfig.KERALA_CENTER_LAT),
                    intent.getDoubleExtra(EXTRA_LONGITUDE, MapConfig.KERALA_CENTER_LON))
                    : new LatLng(MapConfig.KERALA_CENTER_LAT, MapConfig.KERALA_CENTER_LON);
            map.setCameraPosition(new CameraPosition.Builder()
                    .target(target)
                    .zoom(hasPoint ? POINT_ZOOM : MapConfig.INITIAL_ZOOM)
                    .build());
        }
        map.addOnCameraIdleListener(this::renderPoint);
        map.setStyle(new Style.Builder().fromUri(MapConfig.STYLE_URL));
        renderPoint();
    }

    @Nullable
    private LatLng centre() {
        return map == null ? null : map.getCameraPosition().target;
    }

    private void renderPoint() {
        LatLng target = centre();
        if (target == null) {
            binding.confirmButton.setEnabled(false);
            return;
        }
        boolean inside = ItineraryForm.isInServiceArea(target.getLatitude(), target.getLongitude());
        binding.point.setText(getString(R.string.picker_point, target.getLatitude(),
                target.getLongitude()));
        binding.outside.setVisibility(inside ? View.GONE : View.VISIBLE);
        binding.confirmButton.setEnabled(inside);
    }

    private void confirm() {
        LatLng target = centre();
        if (target == null
                || !ItineraryForm.isInServiceArea(target.getLatitude(), target.getLongitude())) {
            return;
        }
        setResult(RESULT_OK, new Intent()
                .putExtra(EXTRA_LATITUDE, target.getLatitude())
                .putExtra(EXTRA_LONGITUDE, target.getLongitude()));
        finish();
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
