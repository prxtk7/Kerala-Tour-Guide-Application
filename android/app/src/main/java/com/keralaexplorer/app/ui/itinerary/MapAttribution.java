package com.keralaexplorer.app.ui.itinerary;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.UnderlineSpan;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.ui.map.MapConfig;

import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.UiSettings;

/**
 * The map credits of the itinerary maps, as on the destination map (M4): an always-visible,
 * linked "© OpenStreetMap contributors" (NFR-024) and MapLibre's "(i)" attribution with a 48 dp
 * touch target and a dark tint (NFR-011).
 */
final class MapAttribution {

    /** Tag MapLibre Native 13.8 gives its attribution ("i") button. */
    private static final String MAPLIBRE_ATTRIBUTION_TAG = "attrView";
    private static final float MAPLIBRE_ATTRIBUTION_PADDING_DP = 14f;

    private MapAttribution() {
    }

    static void setUpOsmCredit(@NonNull Activity activity, @NonNull TextView credit) {
        SpannableString text = new SpannableString(activity.getString(R.string.map_osm_attribution));
        text.setSpan(new UnderlineSpan(), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        credit.setText(text);
        credit.setOnClickListener(v -> {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(MapConfig.OSM_COPYRIGHT_URL)).addCategory(Intent.CATEGORY_BROWSABLE));
            } catch (ActivityNotFoundException e) {
                Toast.makeText(activity, R.string.detail_no_browser, Toast.LENGTH_SHORT).show();
            }
        });
        ViewCompat.setAccessibilityDelegate(credit, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                                                          @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setRoleDescription(activity.getString(R.string.map_link_role));
            }
        });
    }

    static void makeProviderAttributionAccessible(@NonNull Activity activity,
                                                  @NonNull MapView mapView,
                                                  @NonNull MapLibreMap map) {
        UiSettings ui = map.getUiSettings();
        ui.setAttributionEnabled(true);
        ui.setAttributionTintColor(ContextCompat.getColor(activity, R.color.map_attribution_text));
        View button = mapView.findViewWithTag(MAPLIBRE_ATTRIBUTION_TAG);
        if (button == null) {
            return;
        }
        int pad = Math.round(MAPLIBRE_ATTRIBUTION_PADDING_DP
                * activity.getResources().getDisplayMetrics().density);
        button.setPadding(pad, pad, pad, pad);
        ui.setAttributionMargins(Math.max(0, ui.getAttributionMarginLeft() - pad),
                Math.max(0, ui.getAttributionMarginTop() - pad),
                Math.max(0, ui.getAttributionMarginRight() - pad),
                Math.max(0, ui.getAttributionMarginBottom() - pad));
    }
}
