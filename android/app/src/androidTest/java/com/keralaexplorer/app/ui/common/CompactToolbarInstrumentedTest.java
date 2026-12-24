package com.keralaexplorer.app.ui.common;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.res.Configuration;
import android.content.res.Resources;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.keralaexplorer.app.R;

import org.junit.Test;
import org.junit.runner.RunWith;

/** The compact-toolbar rule and the selection badge's spoken description. */
@RunWith(AndroidJUnit4.class)
public class CompactToolbarInstrumentedTest {

    private static Configuration config(int widthDp, float fontScale) {
        Configuration config = new Configuration();
        config.screenWidthDp = widthDp;
        config.fontScale = fontScale;
        return config;
    }

    @Test
    public void narrowWindowsAndLargeFonts_areCompact() {
        assertTrue(CompactToolbar.isCompact(config(320, 1f)));
        assertTrue(CompactToolbar.isCompact(config(360, 1f)));
        assertTrue(CompactToolbar.isCompact(config(399, 1f)));
        assertTrue(CompactToolbar.isCompact(config(427, 2f)));
        assertTrue(CompactToolbar.isCompact(config(427, 1.3f)));
    }

    @Test
    public void wideWindows_areNotCompact_andSmallFontsDoNotWidenTheWindow() {
        assertFalse(CompactToolbar.isCompact(config(400, 1f)));
        assertFalse(CompactToolbar.isCompact(config(427, 1f)));
        assertFalse(CompactToolbar.isCompact(config(399 + 1, 0.85f)));
        assertTrue(CompactToolbar.isCompact(config(380, 0.85f)));
        assertFalse(CompactToolbar.isCompact(config(952, 2f)));
    }

    @Test
    public void badgeDescription_matchesTheMenuItemDescription() {
        Resources res = InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getResources();
        for (int count : new int[] {1, 2, 20}) {
            assertEquals(res.getString(R.string.selection_menu_description, count),
                    res.getQuantityString(R.plurals.selection_menu_badge_description, count,
                            count));
        }
    }
}
