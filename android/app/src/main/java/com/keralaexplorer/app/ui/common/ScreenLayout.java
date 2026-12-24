package com.keralaexplorer.app.ui.common;

import android.content.res.Configuration;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/** Shared layout rules for the authentication and account screens. */
public final class ScreenLayout {

    /** PRODUCT_REQUIREMENTS §9.3.3: panel ~88 % of a portrait phone, at most 420 dp. */
    private static final int PANEL_MAX_WIDTH_DP = 420;
    private static final int PANEL_SIDE_MARGIN_DP = 24;

    private ScreenLayout() {
    }

    /** targetSdk 35+ draws edge to edge; keep content clear of system bars, cutouts and the IME. */
    public static void applySystemBarInsets(@NonNull View root) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout()
                    | WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
    }

    /** Sets the panel width to min(screen width − margins, 420 dp). */
    public static void applyPanelWidth(@NonNull View panel) {
        Configuration config = panel.getResources().getConfiguration();
        int widthDp = Math.min(PANEL_MAX_WIDTH_DP, config.screenWidthDp - 2 * PANEL_SIDE_MARGIN_DP);
        ViewGroup.LayoutParams params = panel.getLayoutParams();
        params.width = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                Math.max(0, widthDp), panel.getResources().getDisplayMetrics()));
        panel.setLayoutParams(params);
    }
}
