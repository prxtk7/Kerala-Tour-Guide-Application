package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Travel preferences of {@code GET}/{@code PUT /users/me/preferences} (TECHNICAL_DESIGN §C5.5;
 * FR-010, FR-011). Times are IST wall-clock {@code HH:MM}.
 */
public final class Preferences {

    /** Pace values (§B4.1). */
    public static final List<String> PACES =
            Collections.unmodifiableList(Arrays.asList("RELAXED", "MODERATE", "PACKED"));

    private static final Pattern CLOCK = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    @SerializedName("preferred_category_codes")
    @Nullable
    private List<String> preferredCategoryCodes;

    @SerializedName("pace")
    @Nullable
    private String pace;

    @SerializedName("default_day_start_time")
    @Nullable
    private String defaultDayStartTime;

    @SerializedName("default_day_end_time")
    @Nullable
    private String defaultDayEndTime;

    @SerializedName("questionnaire_completed")
    private boolean questionnaireCompleted;

    public Preferences() {
    }

    public Preferences(@NonNull List<String> preferredCategoryCodes, @NonNull String pace,
                       @NonNull String defaultDayStartTime, @NonNull String defaultDayEndTime,
                       boolean questionnaireCompleted) {
        this.preferredCategoryCodes = new ArrayList<>(preferredCategoryCodes);
        this.pace = pace;
        this.defaultDayStartTime = defaultDayStartTime;
        this.defaultDayEndTime = defaultDayEndTime;
        this.questionnaireCompleted = questionnaireCompleted;
    }

    /** Preferred categories in category display order; empty when none. */
    @NonNull
    public List<String> getPreferredCategoryCodes() {
        return preferredCategoryCodes == null
                ? Collections.emptyList() : Collections.unmodifiableList(preferredCategoryCodes);
    }

    @Nullable
    public String getPace() {
        return pace;
    }

    @Nullable
    public String getDefaultDayStartTime() {
        return defaultDayStartTime;
    }

    @Nullable
    public String getDefaultDayEndTime() {
        return defaultDayEndTime;
    }

    public boolean isQuestionnaireCompleted() {
        return questionnaireCompleted;
    }

    /** True when every field matches the contract, so the form can show and resend it. */
    public boolean isComplete() {
        if (preferredCategoryCodes == null || !PACES.contains(pace)
                || !isClock(defaultDayStartTime) || !isClock(defaultDayEndTime)) {
            return false;
        }
        for (String code : preferredCategoryCodes) {
            if (code == null || code.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    public static boolean isClock(@Nullable String value) {
        return value != null && CLOCK.matcher(value).matches();
    }
}
