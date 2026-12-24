package com.keralaexplorer.app.ui.catalogue;

import android.content.res.Resources;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.model.DestinationSummaryResponse;

/** Resource-backed text for destination facts shared by the list and the details. */
final class DestinationText {

    private DestinationText() {
    }

    /** "1 h 30 min", "2 h" or "45 min"; {@code null} when unknown. */
    @Nullable
    static String duration(@NonNull Resources res, @Nullable Integer minutes) {
        int[] hm = DestinationFacts.hoursAndMinutes(minutes);
        if (hm == null) {
            return null;
        }
        if (hm[0] == 0) {
            return res.getString(R.string.duration_minutes, hm[1]);
        }
        return hm[1] == 0
                ? res.getString(R.string.duration_hours, hm[0])
                : res.getString(R.string.duration_hours_minutes, hm[0], hm[1]);
    }

    /** "District · Primary category", or whichever is present. */
    @Nullable
    static String meta(@NonNull Resources res, @NonNull DestinationSummaryResponse item) {
        String district = name(item.getDistrict());
        String category = name(item.getPrimaryCategory());
        if (district != null && category != null) {
            return res.getString(R.string.catalogue_meta, district, category);
        }
        return district != null ? district : category;
    }

    /** Explicit note for hours that are not verified (FR-025); {@code null} when verified. */
    @Nullable
    static String hoursNote(@NonNull Resources res, @Nullable String status) {
        switch (DestinationFacts.hoursMode(status)) {
            case UNVERIFIED:
                return res.getString(R.string.hours_not_verified);
            case UNKNOWN:
                return res.getString(R.string.hours_unknown);
            case ALWAYS_OPEN:
                return res.getString(R.string.hours_always_open);
            case VERIFIED:
            default:
                return null;
        }
    }

    @Nullable
    static String name(@Nullable CodeName codeName) {
        return codeName == null ? null : DestinationFacts.text(codeName.getName());
    }
}
