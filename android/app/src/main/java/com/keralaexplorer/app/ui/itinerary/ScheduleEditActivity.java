package com.keralaexplorer.app.ui.itinerary;

import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.timepicker.MaterialTimePicker;
import com.google.android.material.timepicker.TimeFormat;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.databinding.ActivityScheduleEditBinding;
import com.keralaexplorer.app.databinding.DialogTextInputBinding;
import com.keralaexplorer.app.databinding.ItemEditDayBinding;
import com.keralaexplorer.app.databinding.ItemEditIntroBinding;
import com.keralaexplorer.app.databinding.ItemEditSectionBinding;
import com.keralaexplorer.app.databinding.ItemEditStopBinding;
import com.keralaexplorer.app.databinding.ItemItineraryTextBinding;
import com.keralaexplorer.app.ui.common.ScreenLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Edits an itinerary's schedule (FR-063; J-4): stops move earlier or later, to another day, out
 * of or back into the schedule, or are removed; visit lengths and day hours change. Nothing is
 * sent until Save; the server then keeps the order and recalculates the estimated times. A
 * version conflict (FR-067) is explained and offers to reload; it never overwrites.
 */
public class ScheduleEditActivity extends AppCompatActivity {

    public static final String EXTRA_ID = "com.keralaexplorer.app.extra.EDIT_ITINERARY_ID";

    private static final String TAG_START_PICKER = "edit_start_picker";
    private static final String TAG_END_PICKER = "edit_end_picker";

    private ActivityScheduleEditBinding binding;
    private ScheduleEditViewModel viewModel;
    private final Adapter adapter = new Adapter();
    private boolean navigating;
    @Nullable
    private AlertDialog dialog;
    @Nullable
    private ScheduleEditViewModel.State.Status shownStatus;
    /** Day whose hours are being picked, and the start chosen so far. */
    private int pickingDay;
    private int pickedStart = -1;
    /** Stop just moved by an edit: TalkBack focus follows it to its new place. */
    private long focusStopId = -1L;

    @NonNull
    public static Intent intent(@NonNull Context context, long itineraryId) {
        return new Intent(context, ScheduleEditActivity.class).putExtra(EXTRA_ID, itineraryId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityScheduleEditBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> leave());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                leave();
            }
        });
        binding.list.setLayoutManager(new LinearLayoutManager(this));
        binding.list.setAdapter(adapter);
        binding.saveButton.setOnClickListener(v -> save());
        binding.reloadButton.setOnClickListener(v -> viewModel.reload());
        if (savedInstanceState != null) {
            pickingDay = savedInstanceState.getInt("pickingDay");
            pickedStart = savedInstanceState.getInt("pickedStart", -1);
        }
        reattachPicker(TAG_START_PICKER, true);
        reattachPicker(TAG_END_PICKER, false);

        viewModel = new ViewModelProvider(this).get(ScheduleEditViewModel.class);
        viewModel.getState().observe(this, this::render);
        viewModel.startIfNeeded(getIntent().getLongExtra(EXTRA_ID, 0));
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("pickingDay", pickingDay);
        outState.putInt("pickedStart", pickedStart);
    }

    private void render(@NonNull ScheduleEditViewModel.State state) {
        ScheduleEditViewModel.State.Status previous = shownStatus;
        shownStatus = state.status;
        switch (state.status) {
            case SIGNED_OUT:
                if (!navigating) {
                    navigating = true;
                    ScreenStates.openLogin(this);
                }
                return;
            case SAVED:
                if (!navigating) {
                    navigating = true;
                    Toast.makeText(this, R.string.edit_saved, Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                }
                return;
            case LOADING:
                showContent(false);
                ScreenStates.loading(binding.state, R.string.itinerary_loading);
                return;
            case LOAD_FAILED:
                showContent(false);
                ScreenStates.error(this, binding.state, R.string.itinerary_error_title,
                        state.error, v -> viewModel.reload());
                if (state.error != null
                        && state.error.getKind() == AppError.Kind.ITINERARY_NOT_FOUND) {
                    binding.state.stateAction.setVisibility(View.GONE);
                }
                return;
            default:
                break;
        }
        ScheduleDraft draft = state.draft;
        if (draft == null) {
            return;
        }
        showContent(true);
        adapter.submit(draft, state.isEditable());
        if (focusStopId >= 0) {
            focusStop(focusStopId);
            focusStopId = -1L;
        }
        boolean saving = state.status == ScheduleEditViewModel.State.Status.SAVING;
        binding.saveProgress.setVisibility(saving ? View.VISIBLE : View.GONE);
        binding.saveButton.setEnabled(state.isEditable());
        renderSaveError(state, draft);
        if (state.status == ScheduleEditViewModel.State.Status.CONFLICT
                && previous != ScheduleEditViewModel.State.Status.CONFLICT) {
            showConflict();
        }
    }

    private void showContent(boolean content) {
        binding.list.setVisibility(content ? View.VISIBLE : View.GONE);
        binding.saveBar.setVisibility(content ? View.VISIBLE : View.GONE);
        binding.state.getRoot().setVisibility(content ? View.GONE : View.VISIBLE);
    }

    private void renderSaveError(@NonNull ScheduleEditViewModel.State state,
                                 @NonNull ScheduleDraft draft) {
        AppError error = state.error;
        boolean conflict = error != null && error.getKind() == AppError.Kind.VERSION_CONFLICT;
        binding.reloadButton.setVisibility(conflict ? View.VISIBLE : View.GONE);
        if (error == null) {
            binding.saveError.setVisibility(View.GONE);
            return;
        }
        String text;
        if (error.getKind() == AppError.Kind.VALIDATION_ERROR) {
            List<Integer> dayNumbers = new ArrayList<>();
            for (ScheduleDraft.Day day : draft.getDays()) {
                dayNumbers.add(day.dayNumber);
            }
            StringBuilder lines = new StringBuilder();
            for (ScheduleErrors.Line line : ScheduleErrors.lines(error, dayNumbers)) {
                if (lines.length() > 0) {
                    lines.append('\n');
                }
                lines.append(line.dayNumber > 0 ? getString(line.textRes, line.dayNumber)
                        : getString(line.textRes));
            }
            text = lines.toString();
        } else {
            text = ScreenStates.describe(this, error);
        }
        binding.saveError.setText(text);
        binding.saveError.setVisibility(View.VISIBLE);
    }

    private void showConflict() {
        dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.edit_conflict_title)
                .setMessage(R.string.error_version_conflict)
                .setPositiveButton(R.string.edit_reload_latest, (d, w) -> viewModel.reload())
                .setNegativeButton(R.string.action_cancel, (d, w) -> viewModel.dismissConflict())
                .setOnCancelListener(d -> viewModel.dismissConflict())
                .show();
    }

    private void save() {
        ScheduleEditViewModel.State state = viewModel.getState().getValue();
        ScheduleDraft draft = state == null ? null : state.draft;
        if (draft == null) {
            return;
        }
        if (!draft.isChanged()) {
            Snackbar.make(binding.getRoot(), R.string.edit_no_changes, Snackbar.LENGTH_SHORT).show();
            return;
        }
        if (!draft.invalidDayWindows().isEmpty()) {
            binding.saveError.setText(R.string.edit_error_window);
            binding.saveError.setVisibility(View.VISIBLE);
            return;
        }
        viewModel.save();
    }

    private void leave() {
        if (!viewModel.hasChanges()) {
            finish();
            return;
        }
        dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.edit_discard_title)
                .setMessage(R.string.edit_discard_message)
                .setPositiveButton(R.string.edit_discard, (d, w) -> finish())
                .setNegativeButton(R.string.edit_keep_editing, null)
                .show();
    }

    // ------------------------------------------------------------------ edits

    private void apply(@NonNull ScheduleEditViewModel.Edit edit) {
        viewModel.edit(edit);
    }

    /** An edit that moves a stop; accessibility focus follows the stop afterwards. */
    private void applyAndFollow(long stopId, @NonNull ScheduleEditViewModel.Edit edit) {
        focusStopId = stopId;
        viewModel.edit(edit);
    }

    /**
     * Moves TalkBack focus to the stop's summary after the list is rebuilt; otherwise focus falls
     * back to the toolbar and the user loses their place.
     */
    private void focusStop(long stopId) {
        int position = adapter.positionOf(stopId);
        if (position < 0) {
            return;
        }
        binding.list.scrollToPosition(position);
        binding.list.post(() -> binding.list.post(() -> {
            RecyclerView.ViewHolder holder = binding.list.findViewHolderForAdapterPosition(position);
            if (holder instanceof Holder && ((Holder) holder).binding instanceof ItemEditStopBinding) {
                View summary = ((ItemEditStopBinding) ((Holder) holder).binding).summary;
                // Input focus too: keyboard users keep their place, and TalkBack follows it.
                summary.requestFocus();
                summary.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            }
        }));
    }

    private void chooseDay(@NonNull ScheduleDraft draft, @NonNull ScheduleDraft.Item item,
                           boolean fromUnscheduled) {
        ScheduleDraft.Day current = draft.dayOf(item.stopId);
        List<ScheduleDraft.Day> targets = new ArrayList<>();
        for (ScheduleDraft.Day day : draft.getDays()) {
            if (day != current) {
                targets.add(day);
            }
        }
        if (targets.isEmpty()) {
            return;
        }
        String[] labels = new String[targets.size()];
        for (int i = 0; i < targets.size(); i++) {
            ScheduleDraft.Day day = targets.get(i);
            labels[i] = getString(R.string.edit_day_title, day.dayNumber, ItineraryText.date(day.date));
        }
        dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(fromUnscheduled ? R.string.edit_add_to_day_title
                        : R.string.edit_move_day_title, item.name))
                .setItems(labels, (d, which) -> applyAndFollow(item.stopId,
                        dr -> dr.moveToDay(item.stopId, targets.get(which).dayNumber)))
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void changeVisit(@NonNull ScheduleDraft draft, @NonNull ScheduleDraft.Item item) {
        DialogTextInputBinding input = DialogTextInputBinding.inflate(getLayoutInflater());
        input.inputLayout.setHint(getString(R.string.edit_visit_hint));
        FieldLabels.speakLabelWhenFilled(input.inputLayout);
        input.input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(3)});
        Integer current = draft.effectiveOverride(item.stopId);
        int shown = current != null ? current : item.plannedVisitMinutes;
        input.input.setText(shown > 0 ? String.valueOf(shown) : "");
        input.input.setSelection(input.input.length());
        dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.edit_visit_title, item.name))
                .setView(input.getRoot())
                .setPositiveButton(R.string.action_save, null)
                .setNeutralButton(R.string.edit_visit_reset,
                        (d, w) -> apply(dr -> dr.setVisitMinutes(item.stopId, null)))
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        AlertDialog visit = dialog;
        visit.setOnShowListener(d -> visit.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    int minutes;
                    try {
                        minutes = Integer.parseInt(String.valueOf(input.input.getText()).trim());
                    } catch (NumberFormatException e) {
                        minutes = -1;
                    }
                    if (minutes < ScheduleDraft.MIN_VISIT_MINUTES
                            || minutes > ScheduleDraft.MAX_VISIT_MINUTES) {
                        input.inputLayout.setError(getString(R.string.edit_visit_invalid));
                        return;
                    }
                    int value = minutes;
                    apply(dr -> dr.setVisitMinutes(item.stopId, value));
                    visit.dismiss();
                }));
        visit.show();
    }

    private void remove(@NonNull ScheduleDraft draft, @NonNull ScheduleDraft.Item item) {
        if (!draft.canRemove(item.stopId)) {
            Snackbar.make(binding.getRoot(), R.string.edit_cannot_remove_last,
                    Snackbar.LENGTH_LONG).show();
            return;
        }
        applyAndFollow(item.stopId, dr -> dr.remove(item.stopId));
    }

    private void pickHours(@NonNull ScheduleDraft.Day day) {
        pickingDay = day.dayNumber;
        pickedStart = -1;
        showPicker(true, day.getStartMinutes());
    }

    private void showPicker(boolean start, int minutes) {
        MaterialTimePicker picker = new MaterialTimePicker.Builder()
                .setTimeFormat(android.text.format.DateFormat.is24HourFormat(this)
                        ? TimeFormat.CLOCK_24H : TimeFormat.CLOCK_12H)
                .setHour(minutes / 60)
                .setMinute(minutes % 60)
                .setTitleText(getString(start ? R.string.edit_pick_day_start
                        : R.string.edit_pick_day_end, pickingDay))
                .build();
        attachPickerListener(picker, start);
        picker.show(getSupportFragmentManager(), start ? TAG_START_PICKER : TAG_END_PICKER);
    }

    private void reattachPicker(@NonNull String tag, boolean start) {
        Object fragment = getSupportFragmentManager().findFragmentByTag(tag);
        if (fragment instanceof MaterialTimePicker) {
            attachPickerListener((MaterialTimePicker) fragment, start);
        }
    }

    /** Start time first, then the end time; the window is applied when both are chosen. */
    private void attachPickerListener(@NonNull MaterialTimePicker picker, boolean start) {
        picker.addOnPositiveButtonClickListener(v -> {
            int minutes = picker.getHour() * 60 + picker.getMinute();
            ScheduleEditViewModel.State state = viewModel.getState().getValue();
            ScheduleDraft draft = state == null ? null : state.draft;
            ScheduleDraft.Day day = draft == null ? null : draft.day(pickingDay);
            if (day == null) {
                return;
            }
            if (start) {
                pickedStart = minutes;
                showPicker(false, day.getEndMinutes());
            } else {
                int begin = pickedStart >= 0 ? pickedStart : day.getStartMinutes();
                int dayNumber = pickingDay;
                apply(dr -> dr.setDayWindow(dayNumber, begin, minutes));
                pickedStart = -1;
            }
        });
    }

    // ------------------------------------------------------------------ list

    private enum Type { INTRO, DAY, STOP, TEXT, SECTION, UNSCHEDULED, REMOVED }

    private static final class Row {
        final Type type;
        @Nullable
        final ScheduleDraft.Day day;
        @Nullable
        final ScheduleDraft.Item item;
        final int textRes;
        final int index;
        final int count;

        Row(Type type, @Nullable ScheduleDraft.Day day, @Nullable ScheduleDraft.Item item,
            int textRes, int index, int count) {
            this.type = type;
            this.day = day;
            this.item = item;
            this.textRes = textRes;
            this.index = index;
            this.count = count;
        }

        /** Identity for updates: the row type plus its stop, day or text. */
        long key() {
            long base = (long) type.ordinal() << 48;
            if (item != null) {
                return base | item.stopId;
            }
            long dayPart = day == null ? 0 : ((long) day.dayNumber << 32);
            return base | dayPart | (textRes & 0xffffffffL);
        }
    }

    private static long[] keys(@NonNull List<Row> rows) {
        long[] keys = new long[rows.size()];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = rows.get(i).key();
        }
        return keys;
    }

    private final class Adapter extends RecyclerView.Adapter<Holder> {

        @NonNull
        private List<Row> rows = Collections.emptyList();
        @Nullable
        private ScheduleDraft draft;
        private boolean editable;

        void submit(@NonNull ScheduleDraft value, boolean isEditable) {
            draft = value;
            editable = isEditable;
            List<Row> next = new ArrayList<>();
            next.add(new Row(Type.INTRO, null, null, 0, 0, 0));
            for (ScheduleDraft.Day day : value.getDays()) {
                next.add(new Row(Type.DAY, day, null, 0, 0, 0));
                List<ScheduleDraft.Item> stops = day.getStops();
                if (stops.isEmpty()) {
                    next.add(new Row(Type.TEXT, day, null, R.string.edit_day_empty, 0, 0));
                }
                for (int i = 0; i < stops.size(); i++) {
                    next.add(new Row(Type.STOP, day, stops.get(i), 0, i, stops.size()));
                }
            }
            next.add(new Row(Type.SECTION, null, null, R.string.edit_unscheduled_title, 0, 0));
            if (value.getUnscheduled().isEmpty()) {
                next.add(new Row(Type.TEXT, null, null, R.string.edit_unscheduled_empty, 0, 0));
            }
            for (ScheduleDraft.Item item : value.getUnscheduled()) {
                next.add(new Row(Type.UNSCHEDULED, null, item, 0, 0, 0));
            }
            if (!value.getRemoved().isEmpty()) {
                next.add(new Row(Type.SECTION, null, null, R.string.edit_removed_title, 0, 0));
                for (ScheduleDraft.Item item : value.getRemoved()) {
                    next.add(new Row(Type.REMOVED, null, item, 0, 0, 0));
                }
            }
            long[] before = keys(rows);
            rows = next;
            KeyDiff.dispatch(this, before, keys(next));
        }

        int positionOf(long stopId) {
            for (int i = 0; i < rows.size(); i++) {
                ScheduleDraft.Item item = rows.get(i).item;
                if (item != null && item.stopId == stopId) {
                    return i;
                }
            }
            return -1;
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type.ordinal();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            switch (Type.values()[viewType]) {
                case INTRO:
                    return new Holder(ItemEditIntroBinding.inflate(inflater, parent, false));
                case DAY:
                    return new Holder(ItemEditDayBinding.inflate(inflater, parent, false));
                case SECTION:
                    return new Holder(ItemEditSectionBinding.inflate(inflater, parent, false));
                case TEXT:
                    return new Holder(ItemItineraryTextBinding.inflate(inflater, parent, false));
                case STOP:
                case UNSCHEDULED:
                case REMOVED:
                default:
                    return new Holder(ItemEditStopBinding.inflate(inflater, parent, false));
            }
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            Row row = rows.get(position);
            Resources res = getResources();
            ScheduleDraft current = draft;
            if (current == null) {
                return;
            }
            switch (row.type) {
                case INTRO:
                    break;
                case DAY:
                    bindDay((ItemEditDayBinding) holder.binding, res, row);
                    break;
                case SECTION:
                    ItemEditSectionBinding section = (ItemEditSectionBinding) holder.binding;
                    section.title.setText(row.textRes);
                    ViewCompat.setAccessibilityHeading(section.title, true);
                    break;
                case TEXT:
                    ((ItemItineraryTextBinding) holder.binding).text.setText(row.textRes);
                    break;
                default:
                    bindItem((ItemEditStopBinding) holder.binding, res, current, row);
                    break;
            }
        }

        private void bindDay(@NonNull ItemEditDayBinding b, @NonNull Resources res,
                             @NonNull Row row) {
            ScheduleDraft.Day day = row.day;
            if (day == null) {
                return;
            }
            b.title.setText(res.getString(R.string.edit_day_title, day.dayNumber,
                    ItineraryText.date(day.date)));
            ViewCompat.setAccessibilityHeading(b.title, true);
            String start = ItineraryText.clock(day.getStartMinutes());
            String end = ItineraryText.clock(day.getEndMinutes());
            b.hoursButton.setText(res.getString(R.string.edit_day_hours, start, end));
            b.hoursButton.setContentDescription(res.getString(
                    R.string.edit_day_hours_description, day.dayNumber, start, end));
            b.hoursButton.setEnabled(editable);
            b.hoursButton.setOnClickListener(v -> pickHours(day));
            boolean invalid = draft != null && draft.invalidDayWindows().contains(day.dayNumber);
            b.windowError.setVisibility(invalid ? View.VISIBLE : View.GONE);
        }

        private void bindItem(@NonNull ItemEditStopBinding b, @NonNull Resources res,
                              @NonNull ScheduleDraft current, @NonNull Row row) {
            ScheduleDraft.Item item = row.item;
            if (item == null) {
                return;
            }
            b.name.setText(item.name);
            boolean scheduled = row.type == Type.STOP;
            boolean unscheduled = row.type == Type.UNSCHEDULED;
            boolean removed = row.type == Type.REMOVED;
            if (scheduled) {
                b.info.setText(visitInfo(res, current, item));
            } else if (unscheduled) {
                b.info.setText(ItineraryLabels.reason(item.reason));
            } else {
                b.info.setText(R.string.edit_removed_title);
            }
            CharSequence info = b.info.getText();
            if (scheduled && row.day != null) {
                b.summary.setContentDescription(res.getString(R.string.edit_stop_position_description,
                        item.name, row.index + 1, row.count, row.day.dayNumber, info));
            } else {
                b.summary.setContentDescription(res.getString(unscheduled
                        ? R.string.edit_stop_unscheduled_description
                        : R.string.edit_stop_removed_description, item.name, info));
            }
            show(b.up, scheduled && row.index > 0,
                    res.getString(R.string.edit_move_up_description, item.name),
                    v -> applyAndFollow(item.stopId, dr -> dr.moveUp(item.stopId)));
            show(b.down, scheduled && row.index < row.count - 1,
                    res.getString(R.string.edit_move_down_description, item.name),
                    v -> applyAndFollow(item.stopId, dr -> dr.moveDown(item.stopId)));
            boolean otherDays = current.getDays().size() > (scheduled ? 1 : 0);
            show(b.moveDay, (scheduled || unscheduled) && otherDays,
                    res.getString(scheduled ? R.string.edit_move_day_description
                            : R.string.edit_add_to_day_description, item.name),
                    v -> chooseDay(current, item, unscheduled));
            b.moveDay.setText(unscheduled ? R.string.edit_add_to_day : R.string.edit_move_day);
            show(b.visit, scheduled, res.getString(R.string.edit_visit_description, item.name),
                    v -> changeVisit(current, item));
            show(b.unschedule, scheduled,
                    res.getString(R.string.edit_unschedule_description, item.name),
                    v -> applyAndFollow(item.stopId, dr -> dr.unschedule(item.stopId)));
            show(b.remove, scheduled || unscheduled,
                    res.getString(R.string.edit_remove_description, item.name),
                    v -> remove(current, item));
            show(b.restore, removed, res.getString(R.string.edit_restore_description, item.name),
                    v -> applyAndFollow(item.stopId, dr -> dr.restore(item.stopId)));
        }

        private void show(@NonNull View chip, boolean visible, @NonNull String description,
                          @NonNull View.OnClickListener listener) {
            chip.setVisibility(visible ? View.VISIBLE : View.GONE);
            chip.setContentDescription(description);
            chip.setEnabled(editable);
            chip.setOnClickListener(listener);
        }
    }

    /** Planned, user-set or pending visit length of a scheduled stop. */
    @NonNull
    private static String visitInfo(@NonNull Resources res, @NonNull ScheduleDraft draft,
                                    @NonNull ScheduleDraft.Item item) {
        if (draft.hasOverrideChange(item.stopId)) {
            Integer pending = draft.effectiveOverride(item.stopId);
            return pending == null ? res.getString(R.string.edit_visit_reset_pending)
                    : res.getString(R.string.edit_visit_new, ItineraryText.duration(res, pending));
        }
        if (item.savedOverride != null) {
            return res.getString(R.string.edit_visit_yours,
                    ItineraryText.duration(res, item.savedOverride));
        }
        if (item.plannedVisitMinutes <= 0) {
            // Was not scheduled before: the server estimates its length on save.
            return res.getString(R.string.edit_visit_after_save);
        }
        return res.getString(R.string.edit_visit_planned,
                ItineraryText.duration(res, item.plannedVisitMinutes));
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        @NonNull
        final ViewBinding binding;

        Holder(@NonNull ViewBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }

    @VisibleForTesting
    @Nullable
    AlertDialog getDialogForTesting() {
        return dialog;
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) {
            dialog.dismiss();
        }
        super.onDestroy();
    }
}
