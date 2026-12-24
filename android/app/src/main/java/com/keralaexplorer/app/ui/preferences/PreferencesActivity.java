package com.keralaexplorer.app.ui.preferences;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.chip.Chip;
import com.google.android.material.timepicker.MaterialTimePicker;
import com.google.android.material.timepicker.TimeFormat;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.databinding.ActivityPreferencesBinding;
import com.keralaexplorer.app.ui.account.AccountActivity;
import com.keralaexplorer.app.ui.auth.LoginActivity;
import com.keralaexplorer.app.ui.catalogue.DestinationListActivity;
import com.keralaexplorer.app.ui.common.ErrorMessages;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;
import com.keralaexplorer.app.ui.common.ScreenLayout;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;

/**
 * Travel preferences (FR-010, FR-011): preferred categories (zero or more), pace, and usual
 * daily start and end times.
 *
 * <p>As the <b>questionnaire</b>, it follows registration: "Skip for now" (or Back) leaves the
 * server defaults (§B4.1) and the questionnaire open; saving records it as completed. Either way
 * the user lands on the destination list (PRODUCT_REQUIREMENTS J-1), above the account screen. As
 * <b>settings</b>, it is opened from the account screen and the list's "For you" hint, and
 * returns when saved.
 */
public class PreferencesActivity extends AppCompatActivity {

    /** True for the post-registration questionnaire, false for settings. */
    public static final String EXTRA_QUESTIONNAIRE = "com.keralaexplorer.app.extra.QUESTIONNAIRE";

    private static final String TAG_START_PICKER = "start_picker";
    private static final String TAG_END_PICKER = "end_picker";

    private ActivityPreferencesBinding binding;
    private PreferencesViewModel viewModel;
    private boolean questionnaire;
    private boolean navigating;
    private boolean rendering;
    @Nullable
    private List<CodeName> renderedCategories;

    @NonNull
    public static Intent questionnaire(@NonNull Context context) {
        return new Intent(context, PreferencesActivity.class).putExtra(EXTRA_QUESTIONNAIRE, true);
    }

    @NonNull
    public static Intent settings(@NonNull Context context) {
        return new Intent(context, PreferencesActivity.class).putExtra(EXTRA_QUESTIONNAIRE, false);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityPreferencesBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        ScreenLayout.applyPanelWidth(binding.panel);
        ViewCompat.setAccessibilityHeading(binding.heading, true);
        ViewCompat.setAccessibilityHeading(binding.categoriesHeading, true);
        ViewCompat.setAccessibilityHeading(binding.paceHeading, true);
        ViewCompat.setAccessibilityHeading(binding.dayHeading, true);

        questionnaire = getIntent().getBooleanExtra(EXTRA_QUESTIONNAIRE, false);
        if (questionnaire) {
            // The questionnaire has no "up": Skip and Back both continue to the list.
            binding.toolbar.setNavigationIcon(null);
            binding.heading.setText(R.string.preferences_onboarding_title);
            binding.intro.setText(R.string.preferences_onboarding_intro);
            binding.skipButton.setVisibility(View.VISIBLE);
            binding.skipButton.setOnClickListener(v -> finishQuestionnaire());
            binding.stateSkipButton.setOnClickListener(v -> finishQuestionnaire());
            // Back skips the questionnaire rather than leaving the app.
            getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
                @Override
                public void handleOnBackPressed() {
                    finishQuestionnaire();
                }
            });
        } else {
            binding.heading.setText(R.string.preferences_title);
            binding.intro.setText(R.string.preferences_settings_intro);
            binding.toolbar.setNavigationOnClickListener(v -> finish());
        }
        binding.categoriesHelper.setText(R.string.preferences_categories_helper);

        binding.paceGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (!rendering && checkedId != View.NO_ID) {
                viewModel.setPace(paceFor(checkedId));
            }
        });
        binding.startButton.setOnClickListener(v -> pickTime(true));
        binding.endButton.setOnClickListener(v -> pickTime(false));
        binding.saveButton.setOnClickListener(v -> save());
        binding.retryButton.setOnClickListener(v -> viewModel.load());
        binding.reloadButton.setOnClickListener(v -> viewModel.load());
        reattachPicker(TAG_START_PICKER, true);
        reattachPicker(TAG_END_PICKER, false);

        viewModel = new ViewModelProvider(this).get(PreferencesViewModel.class);
        viewModel.getState().observe(this, this::render);
        viewModel.startIfNeeded(questionnaire);
    }

    private void render(@NonNull PreferencesState state) {
        switch (state.getStatus()) {
            case SIGNED_OUT:
                openLogin(state.getError() != null);
                return;
            case SAVED:
                onSaved();
                return;
            case LOADING:
            case LOAD_FAILED:
                renderStateGroup(state);
                return;
            default:
                break;
        }
        binding.stateGroup.setVisibility(View.GONE);
        binding.content.setVisibility(View.VISIBLE);
        PreferencesForm form = state.getForm();
        if (form == null) {
            return;
        }
        rendering = true;
        try {
            renderCategories(state.getCategories(), form, state.isEditable());
            renderPace(form, state.isEditable());
            renderTimes(form, state.isEditable());
        } finally {
            rendering = false;
        }
        boolean saving = state.getStatus() == PreferencesState.Status.SAVING;
        binding.saveProgress.setVisibility(saving ? View.VISIBLE : View.GONE);
        binding.saveButton.setEnabled(state.isEditable());
        binding.skipButton.setEnabled(!saving);
        renderSaveError(state);
    }

    private void renderStateGroup(@NonNull PreferencesState state) {
        binding.content.setVisibility(View.GONE);
        binding.stateGroup.setVisibility(View.VISIBLE);
        boolean loading = state.getStatus() == PreferencesState.Status.LOADING;
        binding.progress.setVisibility(loading ? View.VISIBLE : View.GONE);
        binding.retryButton.setVisibility(loading ? View.GONE : View.VISIBLE);
        binding.stateSkipButton.setVisibility(questionnaire && !loading ? View.VISIBLE : View.GONE);
        binding.stateHint.setVisibility(View.GONE);
        if (loading) {
            binding.stateTitle.setText(R.string.preferences_loading);
            binding.stateMessage.setVisibility(View.GONE);
            return;
        }
        AppError error = state.getError();
        binding.stateTitle.setText(R.string.preferences_load_failed);
        binding.stateMessage.setText(error == null ? getString(R.string.error_unexpected)
                : ErrorMessages.describe(getResources(), error));
        binding.stateMessage.setVisibility(View.VISIBLE);
        if (error != null && error.getKind() == AppError.Kind.UNREACHABLE
                && LocalNetworkPermission.isMissing(this)) {
            binding.stateHint.setText(R.string.local_network_settings_hint);
            binding.stateHint.setVisibility(View.VISIBLE);
        }
    }

    private void renderCategories(@NonNull List<CodeName> categories, @NonNull PreferencesForm form,
                                  boolean editable) {
        if (!categories.equals(renderedCategories)) {
            renderedCategories = categories;
            binding.categoryChips.removeAllViews();
            LayoutInflater inflater = getLayoutInflater();
            for (CodeName category : categories) {
                Chip chip = (Chip) inflater.inflate(R.layout.item_category_chip,
                        binding.categoryChips, false);
                chip.setText(category.getName());
                chip.setTag(category.getCode());
                chip.setOnCheckedChangeListener((button, checked) -> onCategoryToggled(chip, checked));
                binding.categoryChips.addView(chip);
            }
        }
        binding.categoriesHelper.setText(categories.isEmpty()
                ? R.string.preferences_categories_empty : R.string.preferences_categories_helper);
        binding.categoryChips.setVisibility(categories.isEmpty() ? View.GONE : View.VISIBLE);
        for (int i = 0; i < binding.categoryChips.getChildCount(); i++) {
            Chip chip = (Chip) binding.categoryChips.getChildAt(i);
            boolean checked = form.isCategorySelected((String) chip.getTag());
            if (chip.isChecked() != checked) {
                chip.setChecked(checked);
            }
            chip.setEnabled(editable);
        }
    }

    private void onCategoryToggled(@NonNull Chip chip, boolean checked) {
        if (rendering) {
            return;
        }
        if (!viewModel.setCategorySelected((String) chip.getTag(), checked)) {
            // Limit reached: undo the tap and say why.
            rendering = true;
            chip.setChecked(false);
            rendering = false;
            binding.categoriesHelper.setText(R.string.preferences_categories_limit);
        }
    }

    private void renderPace(@NonNull PreferencesForm form, boolean editable) {
        int id = idForPace(form.getPace());
        if (binding.paceGroup.getCheckedRadioButtonId() != id) {
            binding.paceGroup.check(id);
        }
        for (int i = 0; i < binding.paceGroup.getChildCount(); i++) {
            binding.paceGroup.getChildAt(i).setEnabled(editable);
        }
    }

    private void renderTimes(@NonNull PreferencesForm form, boolean editable) {
        String start = formatTime(form.getStartMinutes());
        String end = formatTime(form.getEndMinutes());
        binding.startButton.setText(getString(R.string.preferences_day_start, start));
        binding.startButton.setContentDescription(
                getString(R.string.preferences_day_start_description, start));
        binding.endButton.setText(getString(R.string.preferences_day_end, end));
        binding.endButton.setContentDescription(
                getString(R.string.preferences_day_end_description, end));
        binding.startButton.setEnabled(editable);
        binding.endButton.setEnabled(editable);
        PreferencesForm.WindowProblem problem = form.windowProblem();
        binding.windowError.setVisibility(problem == null ? View.GONE : View.VISIBLE);
        if (problem != null) {
            binding.windowError.setText(windowProblemRes(problem));
        }
    }

    private void renderSaveError(@NonNull PreferencesState state) {
        AppError error = state.getStatus() == PreferencesState.Status.SAVE_FAILED
                ? state.getError() : null;
        binding.errorText.setVisibility(error == null ? View.GONE : View.VISIBLE);
        binding.reloadButton.setVisibility(state.isUnknownCategoryError() ? View.VISIBLE : View.GONE);
        binding.errorHint.setVisibility(View.GONE);
        if (error == null) {
            return;
        }
        if (state.isUnknownCategoryError()) {
            binding.errorText.setText(R.string.preferences_unknown_category);
        } else if (isWindowError(error)) {
            binding.errorText.setText(R.string.preferences_window_invalid);
        } else {
            binding.errorText.setText(ErrorMessages.describe(getResources(), error));
        }
        if (error.getKind() == AppError.Kind.UNREACHABLE && LocalNetworkPermission.isMissing(this)) {
            binding.errorHint.setText(R.string.local_network_settings_hint);
            binding.errorHint.setVisibility(View.VISIBLE);
        }
    }

    private void save() {
        PreferencesState state = viewModel.getState().getValue();
        PreferencesForm form = state == null ? null : state.getForm();
        if (form != null && form.windowProblem() != null) {
            binding.windowError.sendAccessibilityEvent(
                    android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);
            return;
        }
        viewModel.save();
    }

    private void pickTime(boolean start) {
        PreferencesState state = viewModel.getState().getValue();
        PreferencesForm form = state == null ? null : state.getForm();
        if (form == null || !state.isEditable()) {
            return;
        }
        int minutes = start ? form.getStartMinutes() : form.getEndMinutes();
        MaterialTimePicker picker = new MaterialTimePicker.Builder()
                .setTimeFormat(android.text.format.DateFormat.is24HourFormat(this)
                        ? TimeFormat.CLOCK_24H : TimeFormat.CLOCK_12H)
                .setHour(minutes / 60)
                .setMinute(minutes % 60)
                .setTitleText(start ? R.string.preferences_pick_start : R.string.preferences_pick_end)
                .build();
        attachPickerListener(picker, start);
        picker.show(getSupportFragmentManager(), start ? TAG_START_PICKER : TAG_END_PICKER);
    }

    /** A picker restored after rotation needs its listener again. */
    private void reattachPicker(@NonNull String tag, boolean start) {
        Object fragment = getSupportFragmentManager().findFragmentByTag(tag);
        if (fragment instanceof MaterialTimePicker) {
            attachPickerListener((MaterialTimePicker) fragment, start);
        }
    }

    private void attachPickerListener(@NonNull MaterialTimePicker picker, boolean start) {
        picker.addOnPositiveButtonClickListener(v -> {
            int minutes = picker.getHour() * 60 + picker.getMinute();
            if (start) {
                viewModel.setStartMinutes(minutes);
            } else {
                viewModel.setEndMinutes(minutes);
            }
        });
    }

    private void onSaved() {
        if (navigating) {
            return;
        }
        Toast.makeText(this, R.string.preferences_saved, Toast.LENGTH_SHORT).show();
        if (questionnaire) {
            finishQuestionnaire();
        } else {
            navigating = true;
            setResult(RESULT_OK);
            finish();
        }
    }

    /** Leaves the questionnaire for the destination list, with the account screen beneath it. */
    @VisibleForTesting
    void finishQuestionnaire() {
        if (navigating) {
            return;
        }
        navigating = true;
        Intent account = new Intent(this, AccountActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivities(new Intent[] {account, DestinationListActivity.intent(this, false)});
        finish();
    }

    private void openLogin(boolean sessionExpired) {
        if (navigating) {
            return;
        }
        navigating = true;
        startActivity(new Intent(this, LoginActivity.class)
                .putExtra(LoginActivity.EXTRA_SESSION_EXPIRED, sessionExpired)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }

    @NonNull
    private String formatTime(int minutes) {
        return LocalTime.of(minutes / 60, minutes % 60)
                .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT));
    }

    private static boolean isWindowError(@NonNull AppError error) {
        for (AppError.FieldError detail : error.getFieldErrors()) {
            if ("INVALID_TIME_WINDOW".equals(detail.getCode())) {
                return true;
            }
        }
        return false;
    }

    @StringRes
    private static int windowProblemRes(@NonNull PreferencesForm.WindowProblem problem) {
        switch (problem) {
            case TOO_SHORT:
                return R.string.preferences_window_too_short;
            case TOO_LONG:
                return R.string.preferences_window_too_long;
            case END_NOT_AFTER_START:
            default:
                return R.string.preferences_window_order;
        }
    }

    @NonNull
    private static String paceFor(int checkedId) {
        if (checkedId == R.id.paceRelaxed) {
            return "RELAXED";
        }
        if (checkedId == R.id.pacePacked) {
            return "PACKED";
        }
        return "MODERATE";
    }

    private static int idForPace(@NonNull String pace) {
        switch (pace) {
            case "RELAXED":
                return R.id.paceRelaxed;
            case "PACKED":
                return R.id.pacePacked;
            case "MODERATE":
            default:
                return R.id.paceModerate;
        }
    }
}
