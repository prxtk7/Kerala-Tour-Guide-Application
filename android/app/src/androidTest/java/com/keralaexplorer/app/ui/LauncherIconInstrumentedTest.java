package com.keralaexplorer.app.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.keralaexplorer.app.ui.auth.LoginActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

/** On-device launcher icon checks ("Canopy on the Current", docs/brand/README.md). */
@RunWith(AndroidJUnit4.class)
public class LauncherIconInstrumentedTest {

    private static final int ORANGE = 0xFFFF8C00;
    /** Render scale: the 108 dp viewport drawn at 3 px per unit. */
    private static final int SCALE = 3;

    private Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    @Test
    public void applicationIcon_isAdaptive_blackBackground_orangeForeground() throws Exception {
        Context ctx = context();
        PackageManager pm = ctx.getPackageManager();
        ApplicationInfo info = pm.getApplicationInfo(ctx.getPackageName(), 0);
        assertTrue("application icon not set", info.icon != 0);
        assertEquals("Kerala Explorer", pm.getApplicationLabel(info).toString());

        Drawable icon = ctx.getDrawable(info.icon);
        assertTrue("icon is " + icon, icon instanceof AdaptiveIconDrawable);
        AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) icon;

        Drawable background = adaptive.getBackground();
        assertTrue("background is " + background, background instanceof ColorDrawable);
        assertEquals(Color.BLACK, ((ColorDrawable) background).getColor());

        assertNotNull(adaptive.getForeground());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertNotNull("monochrome layer missing (themed icons)", adaptive.getMonochrome());
        }
    }

    @Test
    public void launcherActivity_usesApplicationIcon() throws Exception {
        Context ctx = context();
        PackageManager pm = ctx.getPackageManager();
        ActivityInfo activity = pm.getActivityInfo(new ComponentName(ctx, LoginActivity.class), 0);
        ApplicationInfo app = pm.getApplicationInfo(ctx.getPackageName(), 0);
        assertEquals(app.icon, activity.getIconResource());
    }

    @Test
    public void foreground_rendersCanopyAndWave_withTransparentGap() throws Exception {
        Context ctx = context();
        ApplicationInfo info = ctx.getPackageManager().getApplicationInfo(ctx.getPackageName(), 0);
        Drawable foreground = ((AdaptiveIconDrawable) ctx.getDrawable(info.icon)).getForeground();
        Bitmap bmp = render(foreground);
        try {
            // Canopy body (viewport 50,45), wave body (49,65.6): opaque Tiger Orange.
            assertEquals(ORANGE, px(bmp, 50, 45));
            assertEquals(ORANGE, px(bmp, 49, 65.6));
            // Gap between canopy underside (y~50.8) and wave top edge (y~62): transparent.
            assertEquals(0, Color.alpha(px(bmp, 50, 56)));
            // Reserved outer band and empty corners: transparent.
            assertEquals(0, Color.alpha(px(bmp, 6, 6)));
            assertEquals(0, Color.alpha(px(bmp, 54, 100)));
        } finally {
            bmp.recycle();
        }
    }

    @Test
    public void monochromeLayer_hasSameSilhouetteAsForeground() throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        Context ctx = context();
        ApplicationInfo info = ctx.getPackageManager().getApplicationInfo(ctx.getPackageName(), 0);
        AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) ctx.getDrawable(info.icon);
        Bitmap fg = render(adaptive.getForeground());
        Bitmap mono = render(adaptive.getMonochrome());
        try {
            for (int y = 0; y < fg.getHeight(); y += 3) {
                for (int x = 0; x < fg.getWidth(); x += 3) {
                    assertEquals("alpha differs at " + x + "," + y,
                            Color.alpha(fg.getPixel(x, y)), Color.alpha(mono.getPixel(x, y)));
                }
            }
        } finally {
            fg.recycle();
            mono.recycle();
        }
    }

    private static Bitmap render(Drawable d) {
        int size = 108 * SCALE;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Drawable copy = d.getConstantState() != null ? d.getConstantState().newDrawable().mutate() : d;
        copy.setBounds(0, 0, size, size);
        copy.draw(new Canvas(bmp));
        return bmp;
    }

    private static int px(Bitmap bmp, double vx, double vy) {
        return bmp.getPixel((int) Math.round(vx * SCALE), (int) Math.round(vy * SCALE));
    }
}
