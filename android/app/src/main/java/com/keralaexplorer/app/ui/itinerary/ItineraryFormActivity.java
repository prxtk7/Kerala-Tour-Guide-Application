package com.keralaexplorer.app.ui.itinerary;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.widget.TextViewCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.datepicker.CalendarConstraints;
import com.google.android.material.datepicker.DateValidatorPointForward;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.timepicker.MaterialTimePicker;
import com.google.android.material.timepicker.TimeFormat;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.databinding.ActivityItineraryFormBinding;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;
import com.keralaexplorer.app.ui.common.ScreenLayout;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

/**
 * Creates an itinerary from the selection (FR-050; J-3): name, dates, usual hours and different
 * hours on chosen days, trip style, pace, a start point pinned on the map (or a selected
 * destination's point) with its label, and each destination's priority. Opens the new itinerary
 * when it is generated (FR-055).
 */
public class ItineraryFormActivity extends AppCompatActivity {

    private static final String TAG_DATE = "form_date_picker";
    private static final String TAG_TIME = "form_time_picker";
    /** Which picker is open: survives rotation with the picker fragment. */
    private static final String KEY_PICKING = "picking";
    private static final String KEY_PICKING_DATE = "picking_date";
    private static final String KEY_PICKED_START = "picked_start";

    private static final int PICK_START_DATE = 1;
    private static final int PICK_END_DATE = 2;
    private static final int PICK_DAY_START = 3;
    private static final int PICK_DAY_END = 4;
    private static final int PICK_OVERRIDE_START = 5;
    private static final int PICK_OVERRIDE_END = 6;

    private ActivityItineraryFormBinding binding;
    private ItineraryFormViewModel viewModel;
    private boolean navigating;
    private boolean rendering;
    private int picking;
    @Nullable
    private LocalDate pickingDate;
    private int pickedStart = -1;
    @Nullable
    private AlertDialog dialog;
    /** The "still generating" confirmation, while it is shown. */
    @Nullable
    private AlertDialog leaveDialog;

    /** Enabled only while generating: Back and Up then ask before leaving. */
    private final OnBackPressedCallback generatingBack = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            confirmLeaveWhileGenerating();
        }
    };

    private final ActivityResultLauncher<Intent> mapPicker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                Intent data = result.getData();
                if (result.getResultCode() == RESULT_OK && data != null) {
                    double lat = data.getDoubleExtra(LocationPickerActivity.EXTRA_LATITUDE, 0);
                    double lon = data.getDoubleExtra(LocationPickerActivity.EXTRA_LONGITUDE, 0);
                    viewModel.edit(form -> form.setStartLocation(lat, lon));
                }
            });

    @NonNull
    public static Intent intent(@NonNull Context context) {
        return new Intent(context, ItineraryFormActivity.class);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityItineraryFormBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        // Back and the toolbar's Up go the same way: straight out, except while the itinerary
        // is being generated, when leaving is confirmed first (see confirmLeaveWhileGenerating).
        getOnBackPressedDispatcher().addCallback(this, generatingBack);
        binding.toolbar.setNavigationOnClickListener(
                v -> getOnBackPressedDispatcher().onBackPressed());
        for (View heading : new View[] {binding.datesHeading, binding.hoursHeading,
                binding.dayHoursHeading, binding.styleHeading, binding.paceHeading,
                binding.startHeading, binding.destinationsHeading}) {
            ViewCompat.setAccessibilityHeading(heading, true);
        }
        if (savedInstanceState != null) {
            picking = savedInstanceState.getInt(KEY_PICKING);
            String date = savedInstanceState.getString(KEY_PICKING_DATE);
            pickingDate = date == null ? null : LocalDate.parse(date);
            pickedStart = savedInstanceState.getInt(KEY_PICKED_START, -1);
        }

        FieldLabels.speakLabelWhenFilled(binding.titleLayout);
        FieldLabels.speakLabelWhenFilled(binding.startLabelLayout);
        binding.titleInput.addTextChangedListener(new Watcher(text ->
                viewModel.edit(form -> form.setTitle(text))));
        binding.startLabelInput.addTextChangedListener(new Watcher(text ->
                viewModel.edit(form -> form.setStartLabel(text))));
        binding.startDateButton.setOnClickListener(v -> pickDate(PICK_START_DATE));
        binding.endDateButton.setOnClickListener(v -> pickDate(PICK_END_DATE));
        binding.dayStartButton.setOnClickListener(v -> pickTime(PICK_DAY_START, null));
        binding.dayEndButton.setOnClickListener(v -> pickTime(PICK_DAY_END, null));
        binding.styleGroup.setOnCheckedChangeListener((group, id) -> {
            if (!rendering && id != View.NO_ID) {
                String style = id == R.id.styleTouring ? ItineraryResponse.STYLE_TOURING
                        : ItineraryResponse.STYLE_BASE_CAMP;
                viewModel.edit(form -> form.setTripStyle(style));
            }
        });
        binding.paceGroup.setOnCheckedChangeListener((group, id) -> {
            if (!rendering && id != View.NO_ID) {
                String pace = id == R.id.paceRelaxed ? "RELAXED"
                        : id == R.id.pacePacked ? "PACKED" : "MODERATE";
                viewModel.edit(form -> form.setPace(pace));
            }
        });
        binding.pickOnMapButton.setOnClickListener(v -> openMapPicker());
        binding.useDestinationButton.setOnClickListener(v -> chooseDestinationStart());
        binding.generateButton.setOnClickListener(v -> viewModel.generate());
        reattachPickers();

        viewModel = new ViewModelProvider(this).get(ItineraryFormViewModel.class);
        viewModel.getState().observe(this, this::render);
        viewModel.startIfNeeded(getString(R.string.itinerary_form_default_name));
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_PICKING, picking);
        outState.putString(KEY_PICKING_DATE, pickingDate == null ? null : pickingDate.toString());
        outState.putInt(KEY_PICKED_START, pickedStart);
    }

    // ------------------------------------------------------------------ rendering

    private void render(@NonNull ItineraryFormViewModel.State state) {
        boolean generatingNow = state.status == ItineraryFormViewModel.State.Status.GENERATING;
        generatingBack.setEnabled(generatingNow);
        if (!generatingNow && leaveDialog != null) {
            // The request has finished: leaving no longer needs confirming.
            leaveDialog.dismiss();
            leaveDialog = null;
        }
        switch (state.status) {
            case SIGNED_OUT:
                if (!navigating) {
                    navigating = true;
                    ScreenStates.openLogin(this);
                }
                return;
            case GENERATED:
                if (!navigating) {
                    navigating = true;
                    // The itinerary is saved: open it with the completion action (FR-055).
                    startActivity(ItineraryActivity.created(this, state.itineraryId));
                    finish();
                }
                return;
            case LOADING:
                binding.content.setVisibility(View.GONE);
                ScreenStates.loading(binding.state, R.string.itinerary_form_loading);
                return;
            case LOAD_FAILED:
                binding.content.setVisibility(View.GONE);
                ScreenStates.error(this, binding.state, R.string.itinerary_form_load_failed,
                        state.error,
                        v -> viewModel.load(getString(R.string.itinerary_form_default_name)));
                return;
            default:
                break;
        }
        ItineraryForm form = state.form;
        if (form == null) {
            return;
        }
        binding.state.getRoot().setVisibility(View.GONE);
        binding.content.setVisibility(View.VISIBLE);
        rendering = true;
        try {
            renderFields(form, state);
        } finally {
            rendering = false;
        }
        boolean generating = state.status == ItineraryFormViewModel.State.Status.GENERATING;
        binding.generateProgress.setVisibility(generating ? View.VISIBLE : View.GONE);
        binding.generateButton.setEnabled(state.isEditable());
        binding.generateButton.setText(generating ? R.string.itinerary_form_generating
                : R.string.itinerary_form_generate);
        renderProblems(state.problems);
        renderGenerateError(state);
    }

    private void renderFields(@NonNull ItineraryForm form,
                              @NonNull ItineraryFormViewModel.State state) {
        boolean editable = state.isEditable();
        setText(binding.titleInput, form.getTitle());
        binding.titleInput.setEnabled(editable);
        setText(binding.startLabelInput, form.getStartLabel());
        binding.startLabelInput.setEnabled(editable);

        String start = ItineraryText.date(form.getStartDate());
        String end = ItineraryText.date(form.getEndDate());
        binding.startDateButton.setText(getString(R.string.itinerary_form_start_date, start));
        binding.startDateButton.setContentDescription(
                getString(R.string.itinerary_form_start_date_description, start));
        binding.endDateButton.setText(getString(R.string.itinerary_form_end_date, end));
        binding.endDateButton.setContentDescription(
                getString(R.string.itinerary_form_end_date_description, end));
        long days = ChronoUnit.DAYS.between(form.getStartDate(), form.getEndDate()) + 1;
        binding.dayCount.setVisibility(days >= 1 ? View.VISIBLE : View.GONE);
        if (days >= 1) {
            binding.dayCount.setText(getResources().getQuantityString(
                    R.plurals.itinerary_form_day_count, (int) days, (int) days));
        }

        String dayStart = ItineraryText.clock(form.getDayStartMinutes());
        String dayEnd = ItineraryText.clock(form.getDayEndMinutes());
        binding.dayStartButton.setText(getString(R.string.preferences_day_start, dayStart));
        binding.dayStartButton.setContentDescription(
                getString(R.string.preferences_day_start_description, dayStart));
        binding.dayEndButton.setText(getString(R.string.preferences_day_end, dayEnd));
        binding.dayEndButton.setContentDescription(
                getString(R.string.preferences_day_end_description, dayEnd));
        renderDayRows(form, editable);

        int style = ItineraryResponse.STYLE_TOURING.equals(form.getTripStyle())
                ? R.id.styleTouring : R.id.styleBaseCamp;
        if (binding.styleGroup.getCheckedRadioButtonId() != style) {
            binding.styleGroup.check(style);
        }
        int pace = "RELAXED".equals(form.getPace()) ? R.id.paceRelaxed
                : "PACKED".equals(form.getPace()) ? R.id.pacePacked : R.id.paceModerate;
        if (binding.paceGroup.getCheckedRadioButtonId() != pace) {
            binding.paceGroup.check(pace);
        }
        for (View view : new View[] {binding.startDateButton, binding.endDateButton,
                binding.dayStartButton, binding.dayEndButton, binding.styleBaseCamp,
                binding.styleTouring, binding.paceRelaxed, binding.paceModerate,
                binding.pacePacked, binding.pickOnMapButton}) {
            view.setEnabled(editable);
        }
        binding.useDestinationButton.setEnabled(editable && !viewModel.getPlaces().isEmpty());

        Double lat = form.getStartLatitude();
        Double lon = form.getStartLongitude();
        binding.startPoint.setText(lat == null || lon == null
                ? getString(R.string.itinerary_form_start_none)
                : getString(R.string.itinerary_form_start_point, lat, lon));
        renderDestinations(form, editable);
        binding.directDistanceNote.setText(lat == null || lon == null
                ? R.string.itinerary_form_direct_distance_none
                : R.string.itinerary_form_direct_distance_note);
        binding.leftOut.setVisibility(state.leftOut > 0 ? View.VISIBLE : View.GONE);
    }

    private void renderDayRows(@NonNull ItineraryForm form, boolean editable) {
        binding.dayRows.removeAllViews();
        List<LocalDate> dates = form.tripDates();
        int dayNumber = 0;
        for (LocalDate date : dates) {
            dayNumber++;
            if (dayNumber > ItineraryForm.MAX_TRIP_DAYS) {
                break;
            }
            int number = dayNumber;
            int[] override = form.getOverride(date);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(8);
            row.setPadding(0, pad, 0, 0);
            TextView label = new TextView(this);
            TextViewCompat.setTextAppearance(label,
                    com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
            String hours = override == null ? getString(R.string.itinerary_form_day_usual)
                    : getString(R.string.itinerary_form_day_custom,
                    ItineraryText.clock(override[0]), ItineraryText.clock(override[1]));
            label.setText(getString(R.string.itinerary_form_day_row, number,
                    ItineraryText.date(date), hours));
            row.addView(label);
            LinearLayout buttons = new LinearLayout(this);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            MaterialButton change = textButton(R.string.itinerary_form_day_change,
                    getString(R.string.itinerary_form_day_change_description, number));
            change.setEnabled(editable);
            change.setOnClickListener(v -> pickTime(PICK_OVERRIDE_START, date));
            buttons.addView(change);
            if (override != null) {
                MaterialButton reset = textButton(R.string.itinerary_form_day_reset,
                        getString(R.string.itinerary_form_day_reset_description, number));
                reset.setEnabled(editable);
                reset.setOnClickListener(v -> viewModel.edit(f -> f.clearOverride(date)));
                buttons.addView(reset);
            }
            row.addView(buttons);
            binding.dayRows.addView(row);
        }
    }

    @NonNull
    private MaterialButton textButton(@StringRes int text, @NonNull String description) {
        MaterialButton button = new MaterialButton(this, null,
                androidx.appcompat.R.attr.borderlessButtonStyle);
        button.setText(text);
        button.setContentDescription(description);
        button.setMinHeight(dp(48));
        button.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return button;
    }

    private void renderDestinations(@NonNull ItineraryForm form, boolean editable) {
        // The rows are rebuilt on every change, so a check box toggled from the keyboard would
        // lose focus. Remember which destination's box had it and give it to the new box.
        View focused = binding.destinationRows.findFocus();
        Object refocus = focused == null ? null : focused.getTag();
        binding.destinationRows.removeAllViews();
        for (ItineraryForm.Entry entry : form.getDestinations()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(8), 0, 0);
            TextView name = new TextView(this);
            TextViewCompat.setTextAppearance(name,
                    com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
            name.setText(entry.name);
            name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(name);
            // FR-041: straight-line distance from the chosen start point, never a road distance.
            Integer meters = viewModel.directDistanceMeters(form, entry.id);
            if (meters != null) {
                String distance = ItineraryText.distance(getResources(), meters);
                TextView direct = new TextView(this);
                direct.setId(R.id.directDistance);
                TextViewCompat.setTextAppearance(direct,
                        com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
                direct.setText(getString(R.string.itinerary_form_direct_distance, distance));
                direct.setContentDescription(getString(
                        R.string.itinerary_form_direct_distance_description, entry.name, distance));
                row.addView(direct);
            }
            MaterialCheckBox high = new MaterialCheckBox(this);
            high.setText(R.string.itinerary_form_high_priority);
            high.setContentDescription(
                    getString(R.string.itinerary_form_high_priority_description, entry.name));
            high.setMinHeight(dp(48));
            high.setChecked(entry.high);
            // A new box that starts unchecked has no state description, and TalkBack then
            // announces no state at all; state it explicitly in both cases.
            setCheckedState(high, entry.high);
            high.setEnabled(editable);
            long id = entry.id;
            high.setTag(id);
            high.setOnCheckedChangeListener((button, checked) -> {
                setCheckedState(button, checked);
                if (!rendering) {
                    viewModel.edit(f -> f.setHighPriority(id, checked));
                }
            });
            row.addView(high);
            binding.destinationRows.addView(row);
            if (refocus != null && refocus.equals(id)) {
                high.requestFocus();
            }
        }
    }

    private void setCheckedState(@NonNull View box, boolean checked) {
        ViewCompat.setStateDescription(box, getString(checked
                ? R.string.itinerary_form_checked : R.string.itinerary_form_not_checked));
    }

    private void renderProblems(@NonNull Set<ItineraryForm.Problem> problems) {
        binding.titleLayout.setError(problems.contains(ItineraryForm.Problem.TITLE_MISSING)
                ? getString(R.string.itinerary_problem_title_missing)
                : problems.contains(ItineraryForm.Problem.TITLE_TOO_LONG)
                ? getString(R.string.itinerary_problem_title_too_long) : null);
        showError(binding.datesError, first(problems,
                ItineraryForm.Problem.START_IN_PAST, R.string.itinerary_problem_start_in_past,
                ItineraryForm.Problem.START_TOO_FAR, R.string.itinerary_problem_start_too_far,
                ItineraryForm.Problem.END_BEFORE_START, R.string.itinerary_problem_end_before_start,
                ItineraryForm.Problem.TRIP_TOO_LONG, R.string.itinerary_problem_trip_too_long));
        showError(binding.hoursError, problems.contains(ItineraryForm.Problem.DAY_WINDOW_INVALID)
                ? R.string.preferences_window_invalid : 0);
        showError(binding.dayHoursError,
                problems.contains(ItineraryForm.Problem.OVERRIDE_WINDOW_INVALID)
                        ? R.string.itinerary_problem_override_window : 0);
        binding.startLabelLayout.setError(
                problems.contains(ItineraryForm.Problem.START_LABEL_MISSING)
                        ? getString(R.string.itinerary_problem_label_missing)
                        : problems.contains(ItineraryForm.Problem.START_LABEL_TOO_LONG)
                        ? getString(R.string.itinerary_problem_label_too_long) : null);
        showError(binding.startError, first(problems,
                ItineraryForm.Problem.START_LOCATION_MISSING, R.string.itinerary_problem_start_missing,
                ItineraryForm.Problem.OUTSIDE_SERVICE_AREA, R.string.itinerary_problem_outside_area,
                null, 0, null, 0));
        showError(binding.destinationsError, first(problems,
                ItineraryForm.Problem.NO_DESTINATIONS, R.string.itinerary_problem_no_destinations,
                ItineraryForm.Problem.TOO_MANY_DESTINATIONS, R.string.itinerary_problem_too_many,
                ItineraryForm.Problem.DESTINATION_UNAVAILABLE,
                R.string.itinerary_problem_destination_unavailable, null, 0));
    }

    @StringRes
    private static int first(@NonNull Set<ItineraryForm.Problem> problems,
                             @Nullable ItineraryForm.Problem a, int aRes,
                             @Nullable ItineraryForm.Problem b, int bRes,
                             @Nullable ItineraryForm.Problem c, int cRes,
                             @Nullable ItineraryForm.Problem d, int dRes) {
        if (a != null && problems.contains(a)) {
            return aRes;
        }
        if (b != null && problems.contains(b)) {
            return bRes;
        }
        if (c != null && problems.contains(c)) {
            return cRes;
        }
        if (d != null && problems.contains(d)) {
            return dRes;
        }
        return 0;
    }

    private static void showError(@NonNull TextView view, @StringRes int text) {
        view.setVisibility(text == 0 ? View.GONE : View.VISIBLE);
        if (text != 0) {
            view.setText(text);
        }
    }

    private void renderGenerateError(@NonNull ItineraryFormViewModel.State state) {
        AppError error = state.status == ItineraryFormViewModel.State.Status.GENERATE_FAILED
                ? state.error : null;
        String text = null;
        if (error != null) {
            text = error.getKind() == AppError.Kind.VALIDATION_ERROR
                    ? getString(R.string.itinerary_form_fix)
                    : ScreenStates.describe(this, error);
        } else if (!state.problems.isEmpty()) {
            text = getString(R.string.itinerary_form_fix);
        }
        binding.generateError.setVisibility(text == null ? View.GONE : View.VISIBLE);
        binding.generateError.setText(text);
        boolean hint = error != null && error.getKind() == AppError.Kind.UNREACHABLE
                && LocalNetworkPermission.isMissing(this);
        binding.generateHint.setVisibility(hint ? View.VISIBLE : View.GONE);
        if (hint) {
            binding.generateHint.setText(R.string.local_network_settings_hint);
        }
    }

    // ------------------------------------------------------------------ pickers

    @Nullable
    private ItineraryForm form() {
        ItineraryFormViewModel.State state = viewModel.getState().getValue();
        return state == null || !state.isEditable() ? null : state.form;
    }

    private void pickDate(int which) {
        ItineraryForm form = form();
        if (form == null) {
            return;
        }
        picking = which;
        LocalDate current = which == PICK_START_DATE ? form.getStartDate() : form.getEndDate();
        LocalDate today = ItineraryFormViewModel.today();
        CalendarConstraints constraints = new CalendarConstraints.Builder()
                .setValidator(DateValidatorPointForward.from(utcMillis(today)))
                .setStart(utcMillis(today.withDayOfMonth(1)))
                .setEnd(utcMillis(today.plusDays(ItineraryForm.MAX_DAYS_AHEAD
                        + ItineraryForm.MAX_TRIP_DAYS)))
                .build();
        MaterialDatePicker<Long> picker = MaterialDatePicker.Builder.datePicker()
                .setTitleText(which == PICK_START_DATE ? R.string.itinerary_form_pick_start_date
                        : R.string.itinerary_form_pick_end_date)
                .setSelection(utcMillis(current))
                .setCalendarConstraints(constraints)
                .build();
        attachDateListener(picker);
        picker.show(getSupportFragmentManager(), TAG_DATE);
    }

    @SuppressWarnings("unchecked")
    private void reattachPickers() {
        Object date = getSupportFragmentManager().findFragmentByTag(TAG_DATE);
        if (date instanceof MaterialDatePicker) {
            attachDateListener((MaterialDatePicker<Long>) date);
        }
        Object time = getSupportFragmentManager().findFragmentByTag(TAG_TIME);
        if (time instanceof MaterialTimePicker) {
            attachTimeListener((MaterialTimePicker) time);
        }
    }

    private void attachDateListener(@NonNull MaterialDatePicker<Long> picker) {
        picker.addOnPositiveButtonClickListener(selection -> {
            if (selection == null) {
                return;
            }
            LocalDate chosen = Instant.ofEpochMilli(selection).atZone(ZoneOffset.UTC).toLocalDate();
            int which = picking;
            viewModel.edit(form -> {
                if (which == PICK_START_DATE) {
                    // Keep the trip length when the start moves.
                    long length = Math.max(0,
                            ChronoUnit.DAYS.between(form.getStartDate(), form.getEndDate()));
                    form.setDates(chosen, chosen.plusDays(length));
                } else {
                    form.setDates(form.getStartDate(), chosen);
                }
            });
        });
    }

    private static long utcMillis(@NonNull LocalDate date) {
        return date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    }

    private void pickTime(int which, @Nullable LocalDate date) {
        ItineraryForm form = form();
        if (form == null) {
            return;
        }
        picking = which;
        pickingDate = date;
        int minutes;
        int title;
        int dayNumber = date == null ? 0
                : (int) ChronoUnit.DAYS.between(form.getStartDate(), date) + 1;
        int[] override = date == null ? null : form.getOverride(date);
        switch (which) {
            case PICK_DAY_START:
                minutes = form.getDayStartMinutes();
                title = 0;
                break;
            case PICK_DAY_END:
                minutes = form.getDayEndMinutes();
                title = 0;
                break;
            case PICK_OVERRIDE_START:
                minutes = override != null ? override[0] : form.getDayStartMinutes();
                title = R.string.itinerary_form_pick_day_start;
                break;
            case PICK_OVERRIDE_END:
            default:
                minutes = override != null ? override[1] : form.getDayEndMinutes();
                title = R.string.itinerary_form_pick_day_end;
                break;
        }
        String titleText = which == PICK_DAY_START ? getString(R.string.preferences_pick_start)
                : which == PICK_DAY_END ? getString(R.string.preferences_pick_end)
                : getString(title, dayNumber);
        MaterialTimePicker picker = new MaterialTimePicker.Builder()
                .setTimeFormat(android.text.format.DateFormat.is24HourFormat(this)
                        ? TimeFormat.CLOCK_24H : TimeFormat.CLOCK_12H)
                .setHour(minutes / 60)
                .setMinute(minutes % 60)
                .setTitleText(titleText)
                .build();
        attachTimeListener(picker);
        picker.show(getSupportFragmentManager(), TAG_TIME);
    }

    private void attachTimeListener(@NonNull MaterialTimePicker picker) {
        picker.addOnPositiveButtonClickListener(v -> {
            int minutes = picker.getHour() * 60 + picker.getMinute();
            int which = picking;
            LocalDate date = pickingDate;
            switch (which) {
                case PICK_DAY_START:
                    viewModel.edit(form -> form.setDayStartMinutes(minutes));
                    break;
                case PICK_DAY_END:
                    viewModel.edit(form -> form.setDayEndMinutes(minutes));
                    break;
                case PICK_OVERRIDE_START:
                    // Then ask for the end of that day.
                    pickedStart = minutes;
                    binding.getRoot().post(() -> pickTime(PICK_OVERRIDE_END, date));
                    break;
                case PICK_OVERRIDE_END:
                    if (date != null) {
                        int begin = pickedStart;
                        viewModel.edit(form -> {
                            int[] old = form.getOverride(date);
                            int start = begin >= 0 ? begin
                                    : old != null ? old[0] : form.getDayStartMinutes();
                            form.setOverride(date, start, minutes);
                        });
                    }
                    pickedStart = -1;
                    break;
                default:
                    break;
            }
        });
    }

    private void openMapPicker() {
        ItineraryForm form = form();
        if (form == null) {
            return;
        }
        mapPicker.launch(LocationPickerActivity.intent(this, form.getStartLatitude(),
                form.getStartLongitude()));
    }

    private void chooseDestinationStart() {
        List<ItineraryFormViewModel.Place> places = viewModel.getPlaces();
        if (places.isEmpty() || form() == null) {
            return;
        }
        String[] names = new String[places.size()];
        for (int i = 0; i < places.size(); i++) {
            names[i] = places.get(i).name;
        }
        dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.itinerary_form_use_destination_title)
                .setItems(names, (d, which) -> {
                    ItineraryFormViewModel.Place place = places.get(which);
                    viewModel.edit(form -> {
                        form.setStartLocation(place.latitude, place.longitude);
                        if (form.getStartLabel().trim().isEmpty()) {
                            form.setStartLabel(place.name);
                        }
                    });
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    // ------------------------------------------------------------------ leaving

    /**
     * Back or Up while generating. The server may already be saving the itinerary, and leaving
     * only stops this device waiting for the answer: it does not undo a save. The message says
     * so, and that the selection is kept, so the user checks the saved list before trying again.
     */
    private void confirmLeaveWhileGenerating() {
        if (leaveDialog != null && leaveDialog.isShowing()) {
            return;
        }
        leaveDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.itinerary_form_leave_title)
                .setMessage(R.string.itinerary_form_leave_message)
                .setPositiveButton(R.string.itinerary_form_leave, (d, which) -> {
                    leaveDialog = null;
                    navigating = true;
                    finish();
                })
                .setNegativeButton(R.string.itinerary_form_keep_waiting,
                        (d, which) -> leaveDialog = null)
                .setOnCancelListener(d -> leaveDialog = null)
                .show();
    }

    @VisibleForTesting
    @Nullable
    AlertDialog getLeaveDialogForTesting() {
        return leaveDialog;
    }

    // ------------------------------------------------------------------ helpers

    private static void setText(@NonNull TextView view, @NonNull String text) {
        if (!text.contentEquals(view.getText())) {
            view.setText(text);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        if (leaveDialog != null) {
            leaveDialog.dismiss();
            leaveDialog = null;
        }
        if (dialog != null) {
            dialog.dismiss();
        }
        super.onDestroy();
    }

    /** Forwards text edits made by the user (not by rendering). */
    private final class Watcher implements TextWatcher {
        private final java.util.function.Consumer<String> onChange;

        Watcher(@NonNull java.util.function.Consumer<String> onChange) {
            this.onChange = onChange;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            if (!rendering) {
                onChange.accept(s.toString());
            }
        }
    }
}
