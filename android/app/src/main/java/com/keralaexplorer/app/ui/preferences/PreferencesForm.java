package com.keralaexplorer.app.ui.preferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.model.Preferences;
import com.keralaexplorer.app.data.model.PreferencesRequest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Editable copy of the travel preferences (FR-010, FR-011) with the client-side checks that
 * mirror TECHNICAL_DESIGN §C5.6: at most 12 preferred categories, and a daily window of 120–960
 * minutes with the start before the end. Times are minutes since midnight (IST wall clock).
 */
public final class PreferencesForm {

    public static final int MAX_CATEGORIES = 12;
    public static final int MIN_WINDOW_MINUTES = 120;
    public static final int MAX_WINDOW_MINUTES = 960;

    /** Defaults of a new account (TECHNICAL_DESIGN §B4.1), applied when the questionnaire is skipped. */
    public static final String DEFAULT_PACE = "MODERATE";
    public static final int DEFAULT_START_MINUTES = 9 * 60;
    public static final int DEFAULT_END_MINUTES = 18 * 60;

    private static final int MINUTES_PER_DAY = 24 * 60;

    /** Why a daily window is rejected. */
    public enum WindowProblem {
        END_NOT_AFTER_START,
        TOO_SHORT,
        TOO_LONG
    }

    @NonNull
    private final LinkedHashSet<String> categoryCodes;
    @NonNull
    private String pace;
    private int startMinutes;
    private int endMinutes;

    private PreferencesForm(@NonNull List<String> categoryCodes, @NonNull String pace,
                            int startMinutes, int endMinutes) {
        this.categoryCodes = new LinkedHashSet<>(categoryCodes);
        this.pace = pace;
        this.startMinutes = startMinutes;
        this.endMinutes = endMinutes;
    }

    /** A form holding {@code preferences}, which must be {@link Preferences#isComplete()}. */
    @NonNull
    public static PreferencesForm from(@NonNull Preferences preferences) {
        if (!preferences.isComplete()) {
            throw new IllegalArgumentException("incomplete preferences");
        }
        return new PreferencesForm(preferences.getPreferredCategoryCodes(),
                preferences.getPace(), parseClock(preferences.getDefaultDayStartTime()),
                parseClock(preferences.getDefaultDayEndTime()));
    }

    @NonNull
    public static PreferencesForm defaults() {
        return new PreferencesForm(Collections.emptyList(), DEFAULT_PACE, DEFAULT_START_MINUTES,
                DEFAULT_END_MINUTES);
    }

    @NonNull
    public PreferencesForm copy() {
        return new PreferencesForm(new ArrayList<>(categoryCodes), pace, startMinutes, endMinutes);
    }

    public boolean isCategorySelected(@NonNull String code) {
        return categoryCodes.contains(code);
    }

    @NonNull
    public Set<String> getCategoryCodes() {
        return Collections.unmodifiableSet(categoryCodes);
    }

    /**
     * Selects or clears {@code code}. Returns {@code false}, changing nothing, when selecting it
     * would exceed {@link #MAX_CATEGORIES}.
     */
    public boolean setCategorySelected(@NonNull String code, boolean selected) {
        if (!selected) {
            categoryCodes.remove(code);
            return true;
        }
        if (categoryCodes.contains(code)) {
            return true;
        }
        if (categoryCodes.size() >= MAX_CATEGORIES) {
            return false;
        }
        categoryCodes.add(code);
        return true;
    }

    @NonNull
    public String getPace() {
        return pace;
    }

    public void setPace(@NonNull String pace) {
        if (!Preferences.PACES.contains(pace)) {
            throw new IllegalArgumentException("unknown pace " + pace);
        }
        this.pace = pace;
    }

    public int getStartMinutes() {
        return startMinutes;
    }

    public int getEndMinutes() {
        return endMinutes;
    }

    public void setStartMinutes(int minutes) {
        startMinutes = checkMinutes(minutes);
    }

    public void setEndMinutes(int minutes) {
        endMinutes = checkMinutes(minutes);
    }

    /** {@code null} when the daily window is acceptable. */
    @Nullable
    public WindowProblem windowProblem() {
        return windowProblem(startMinutes, endMinutes);
    }

    @Nullable
    public static WindowProblem windowProblem(int startMinutes, int endMinutes) {
        int window = endMinutes - startMinutes;
        if (window <= 0) {
            return WindowProblem.END_NOT_AFTER_START;
        }
        if (window < MIN_WINDOW_MINUTES) {
            return WindowProblem.TOO_SHORT;
        }
        if (window > MAX_WINDOW_MINUTES) {
            return WindowProblem.TOO_LONG;
        }
        return null;
    }

    /**
     * The full-replacement body. Known categories are sent in {@code categoryOrder}; codes the
     * category list does not contain are kept, after them, so nothing is dropped silently.
     */
    @NonNull
    public PreferencesRequest toRequest(@NonNull List<CodeName> categoryOrder,
                                        boolean markQuestionnaireCompleted) {
        List<String> codes = new ArrayList<>();
        for (CodeName category : categoryOrder) {
            if (categoryCodes.contains(category.getCode())) {
                codes.add(category.getCode());
            }
        }
        for (String code : categoryCodes) {
            if (!codes.contains(code)) {
                codes.add(code);
            }
        }
        return new PreferencesRequest(codes, pace, formatClock(startMinutes),
                formatClock(endMinutes), markQuestionnaireCompleted);
    }

    /** {@code "HH:MM"} → minutes since midnight. */
    public static int parseClock(@NonNull String value) {
        if (!Preferences.isClock(value)) {
            throw new IllegalArgumentException("not HH:MM: " + value);
        }
        return Integer.parseInt(value.substring(0, 2)) * 60 + Integer.parseInt(value.substring(3));
    }

    /** Minutes since midnight → {@code "HH:MM"}. */
    @NonNull
    public static String formatClock(int minutes) {
        checkMinutes(minutes);
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
    }

    private static int checkMinutes(int minutes) {
        if (minutes < 0 || minutes >= MINUTES_PER_DAY) {
            throw new IllegalArgumentException("minutes out of range: " + minutes);
        }
        return minutes;
    }
}
