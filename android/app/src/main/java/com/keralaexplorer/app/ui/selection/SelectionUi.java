package com.keralaexplorer.app.ui.selection;

import android.content.res.Resources;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.core.view.MenuItemCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.badge.BadgeDrawable;
import com.google.android.material.badge.BadgeUtils;
import com.google.android.material.badge.ExperimentalBadgeUtils;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.snackbar.Snackbar;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.selection.SelectionStore;
import com.keralaexplorer.app.ui.common.CompactToolbar;

/**
 * Shared add/remove behaviour of the trip selection (FR-040) on the list, details and map
 * screens. Each change is confirmed in a Snackbar, which TalkBack reads; a full selection is
 * refused with the reason.
 */
public final class SelectionUi {

    private SelectionUi() {
    }

    /**
     * Adds {@code id} when {@code select}, otherwise removes it, and says so. Returns whether
     * the destination is selected afterwards (unchanged when the selection is full).
     */
    public static boolean setSelected(@NonNull View anchor, @NonNull SelectionStore store, long id,
                                      @NonNull String name, boolean select) {
        Resources res = anchor.getResources();
        if (!select) {
            if (store.remove(id)) {
                Snackbar.make(anchor, res.getString(R.string.selection_removed, name),
                        Snackbar.LENGTH_SHORT).show();
            }
            return false;
        }
        switch (store.add(id)) {
            case ADDED:
                Snackbar.make(anchor, res.getString(R.string.selection_added, name, store.size()),
                        Snackbar.LENGTH_SHORT).show();
                return true;
            case FULL:
                Snackbar.make(anchor, R.string.selection_full, Snackbar.LENGTH_LONG).show();
                return false;
            case ALREADY_SELECTED:
            default:
                return true;
        }
    }

    /** "Add to selection" or "Remove from selection". */
    public static void bindButton(@NonNull MaterialButton button, boolean selected) {
        button.setText(selected ? R.string.selection_remove : R.string.selection_add);
    }

    /** Toolbar entry to the selection screen, with the current count. */
    public static void bindMenuItem(@NonNull MenuItem item, @NonNull Resources res, int count) {
        item.setTitle(res.getString(R.string.selection_menu, count));
        MenuItemCompat.setContentDescription(item,
                res.getString(R.string.selection_menu_description, count));
    }

    /**
     * Binds the toolbar's {@code action_selection} item. On compact windows
     * ({@link CompactToolbar}) the item is an icon with a count badge instead of the text
     * "Selection (n)"; TalkBack still reads "Your selection, n of 20 destinations".
     */
    @OptIn(markerClass = ExperimentalBadgeUtils.class)
    public static void bindToolbar(@NonNull MaterialToolbar toolbar, int count) {
        MenuItem item = toolbar.getMenu().findItem(R.id.action_selection);
        if (item == null) {
            return;
        }
        bindMenuItem(item, toolbar.getResources(), count);
        if (!CompactToolbar.isCompact(toolbar.getContext())) {
            return;
        }
        item.setIcon(R.drawable.ic_home_selection);
        BadgeDrawable badge = (BadgeDrawable) toolbar.getTag(R.id.selectionBadge);
        if (badge == null) {
            badge = BadgeDrawable.create(toolbar.getContext());
            // Replaces the item's description while visible (BadgeUtils), so it says the same.
            badge.setContentDescriptionQuantityStringsResource(
                    R.plurals.selection_menu_badge_description);
            toolbar.setTag(R.id.selectionBadge, badge);
        } else {
            BadgeUtils.detachBadgeDrawable(badge, toolbar, R.id.action_selection);
        }
        badge.setNumber(count);
        badge.setVisible(count > 0);
        BadgeUtils.attachBadgeDrawable(badge, toolbar, R.id.action_selection);
    }
}
