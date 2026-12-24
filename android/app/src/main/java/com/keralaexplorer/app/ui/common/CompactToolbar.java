package com.keralaexplorer.app.ui.common;

import android.content.Context;
import android.content.res.Configuration;
import android.view.MenuItem;

import androidx.annotation.DrawableRes;
import androidx.annotation.IdRes;
import androidx.annotation.NonNull;
import androidx.appcompat.widget.Toolbar;

/**
 * Toolbar actions on narrow windows. Text actions ("Selection (3)", "Edit schedule") leave
 * little room for the screen title on a 320–400 dp phone, or at large font sizes, so there
 * they become icon buttons; the title stays the long-press tooltip and the content
 * description is unchanged.
 */
public final class CompactToolbar {

    /** Width, in dp divided by the font scale, below which actions are shown as icons. */
    static final float COMPACT_WIDTH_DP = 400f;

    private CompactToolbar() {
    }

    /** Whether the window is narrow for its font size. */
    public static boolean isCompact(@NonNull Context context) {
        return isCompact(context.getResources().getConfiguration());
    }

    static boolean isCompact(@NonNull Configuration config) {
        float scale = Math.max(1f, config.fontScale);
        return config.screenWidthDp / scale < COMPACT_WIDTH_DP;
    }

    /** Gives {@code itemId} an icon on compact windows, so it is shown without its text. */
    public static void useIconWhenCompact(@NonNull Toolbar toolbar, @IdRes int itemId,
                                          @DrawableRes int icon) {
        if (!isCompact(toolbar.getContext())) {
            return;
        }
        MenuItem item = toolbar.getMenu().findItem(itemId);
        if (item != null) {
            item.setIcon(icon);
        }
    }
}
