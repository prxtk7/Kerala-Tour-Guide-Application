package com.keralaexplorer.app.data.repository;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Search text and filters for {@code GET /destinations} (FR-021, FR-022, FR-024). Filters combine
 * with AND on the server; {@code null} means "not filtered".
 *
 * <p>"For you" (FR-024) sends the user's preferred categories as repeated {@code category}
 * values, which the server matches with OR (TECHNICAL_DESIGN §C7.2). A single category filter
 * cannot be combined with that set in one request, so the two replace each other.
 */
public final class DestinationQuery {

    public static final DestinationQuery ALL = new DestinationQuery(null, null, null);

    @Nullable
    private final String text;
    @Nullable
    private final String districtCode;
    @Nullable
    private final String categoryCode;
    /** Preferred categories while "For you" is on; empty when it is off. */
    @NonNull
    private final List<String> forYouCategoryCodes;

    public DestinationQuery(@Nullable String text, @Nullable String districtCode,
                            @Nullable String categoryCode) {
        this(text, districtCode, categoryCode, Collections.emptyList());
    }

    private DestinationQuery(@Nullable String text, @Nullable String districtCode,
                             @Nullable String categoryCode,
                             @NonNull List<String> forYouCategoryCodes) {
        this.text = emptyToNull(text);
        this.districtCode = emptyToNull(districtCode);
        this.categoryCode = forYouCategoryCodes.isEmpty() ? emptyToNull(categoryCode) : null;
        this.forYouCategoryCodes =
                Collections.unmodifiableList(new ArrayList<>(forYouCategoryCodes));
    }

    @Nullable
    public String getText() {
        return text;
    }

    @Nullable
    public String getDistrictCode() {
        return districtCode;
    }

    @Nullable
    public String getCategoryCode() {
        return categoryCode;
    }

    @NonNull
    public List<String> getForYouCategoryCodes() {
        return forYouCategoryCodes;
    }

    public boolean isForYou() {
        return !forYouCategoryCodes.isEmpty();
    }

    /** The {@code category} query values: the "For you" set, the single filter, or none. */
    @NonNull
    public List<String> categoryValues() {
        if (isForYou()) {
            return forYouCategoryCodes;
        }
        return categoryCode == null
                ? Collections.emptyList() : Collections.singletonList(categoryCode);
    }

    /** True when search text or any filter narrows the catalogue. */
    public boolean isNarrowed() {
        return text != null || districtCode != null || categoryCode != null || isForYou();
    }

    @NonNull
    public DestinationQuery withText(@Nullable String newText) {
        return new DestinationQuery(newText, districtCode, categoryCode, forYouCategoryCodes);
    }

    @NonNull
    public DestinationQuery withDistrict(@Nullable String code) {
        return new DestinationQuery(text, code, categoryCode, forYouCategoryCodes);
    }

    /** A single category filter; turns "For you" off. */
    @NonNull
    public DestinationQuery withCategory(@Nullable String code) {
        return new DestinationQuery(text, districtCode, code, Collections.emptyList());
    }

    /**
     * "For you" with the given preferred categories (FR-024), replacing the category filter; an
     * empty list turns it off.
     */
    @NonNull
    public DestinationQuery withForYou(@NonNull List<String> codes) {
        return new DestinationQuery(text, districtCode, codes.isEmpty() ? categoryCode : null,
                codes);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DestinationQuery)) {
            return false;
        }
        DestinationQuery that = (DestinationQuery) o;
        return Objects.equals(text, that.text) && Objects.equals(districtCode, that.districtCode)
                && Objects.equals(categoryCode, that.categoryCode)
                && forYouCategoryCodes.equals(that.forYouCategoryCodes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(text, districtCode, categoryCode, forYouCategoryCodes);
    }

    @Nullable
    private static String emptyToNull(@Nullable String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
