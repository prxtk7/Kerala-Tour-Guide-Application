package com.keralaexplorer.app.ui.itinerary;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.DestinationSummaryResponse;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.databinding.ActivityItineraryBinding;
import com.keralaexplorer.app.databinding.DialogTextInputBinding;
import com.keralaexplorer.app.ui.account.AccountActivity;
import com.keralaexplorer.app.ui.catalogue.DestinationDetailActivity;
import com.keralaexplorer.app.ui.common.CompactToolbar;
import com.keralaexplorer.app.ui.common.ScreenLayout;

/**
 * One saved itinerary (FR-052, FR-053, FR-056, FR-061): the heuristic-plan notice, the
 * estimated-travel banner, feasibility, each day with its stops, "Est." legs and issues, and the
 * unscheduled destinations with reasons. The toolbar edits the schedule (FR-063), renames
 * (FR-062) and deletes after confirmation (FR-065).
 */
public class ItineraryActivity extends AppCompatActivity {

    public static final String EXTRA_ID = "com.keralaexplorer.app.extra.ITINERARY_ID";
    /**
     * Set only when the itinerary was just generated and saved: the screen then confirms the
     * save and offers "View My Itineraries". Being an intent extra, it survives rotation.
     */
    public static final String EXTRA_CREATED = "com.keralaexplorer.app.extra.ITINERARY_CREATED";

    private ActivityItineraryBinding binding;
    private ItineraryViewModel viewModel;
    private ItineraryAdapter adapter;
    private boolean navigating;
    /** Opened straight after generation ({@link #EXTRA_CREATED}). */
    private boolean justCreated;
    @Nullable
    private AlertDialog dialog;

    private final ActivityResultLauncher<Intent> editor = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    // The editor saved a new version: show it with its recalculated times.
                    viewModel.load();
                }
            });

    @NonNull
    public static Intent intent(@NonNull Context context, long id) {
        return new Intent(context, ItineraryActivity.class).putExtra(EXTRA_ID, id);
    }

    /** The itinerary that was just generated (and so saved) by the request form. */
    @NonNull
    public static Intent created(@NonNull Context context, long id) {
        return intent(context, id).putExtra(EXTRA_CREATED, true);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityItineraryBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.toolbar.inflateMenu(R.menu.menu_itinerary);
        CompactToolbar.useIconWhenCompact(binding.toolbar, R.id.action_edit, R.drawable.ic_edit);
        binding.toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_edit) {
                openEditor();
                return true;
            }
            if (id == R.id.action_rename) {
                showRename();
                return true;
            }
            if (id == R.id.action_delete) {
                confirmDelete();
                return true;
            }
            return false;
        });

        adapter = new ItineraryAdapter(new ItineraryAdapter.Listener() {
            @Override
            public void onDayMap(@NonNull ItineraryResponse.Day day) {
                startActivity(DayMapActivity.intent(ItineraryActivity.this, day));
            }

            @Override
            public void onDestination(@NonNull DestinationSummaryResponse destination) {
                startActivity(DestinationDetailActivity.intent(ItineraryActivity.this,
                        destination.getId(), destination.getName()));
            }
        });
        binding.list.setLayoutManager(new LinearLayoutManager(this));
        binding.list.setAdapter(adapter);

        // Completion (FR-055): only straight after generation. The itinerary is already saved
        // by POST /itineraries/generate, so this only navigates; it sends nothing.
        justCreated = getIntent().getBooleanExtra(EXTRA_CREATED, false);
        binding.completionBar.setVisibility(justCreated ? View.VISIBLE : View.GONE);
        binding.viewItinerariesButton.setOnClickListener(v -> openMyItineraries());

        viewModel = new ViewModelProvider(this).get(ItineraryViewModel.class);
        viewModel.getState().observe(this, this::render);
        viewModel.getMessages().observe(this, event -> {
            ItineraryViewModel.Message message = event == null ? null : event.consume();
            if (message == null) {
                return;
            }
            String text = message.error != null ? ScreenStates.describe(this, message.error)
                    : getString(message.textRes);
            Snackbar.make(binding.getRoot(), text, Snackbar.LENGTH_LONG).show();
        });
        viewModel.startIfNeeded(getIntent().getLongExtra(EXTRA_ID, 0));
    }

    private void render(@NonNull ItineraryViewModel.State state) {
        switch (state.status) {
            case SIGNED_OUT:
                if (!navigating) {
                    navigating = true;
                    ScreenStates.openLogin(this);
                }
                return;
            case DELETED:
                if (!navigating) {
                    navigating = true;
                    Toast.makeText(this, R.string.itinerary_deleted, Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                }
                return;
            default:
                break;
        }
        boolean content = state.status == ItineraryViewModel.State.Status.CONTENT
                && state.itinerary != null;
        binding.list.setVisibility(content ? View.VISIBLE : View.GONE);
        binding.busy.setVisibility(content && state.busy ? View.VISIBLE : View.GONE);
        setActionsEnabled(content && !state.busy);
        // Not while a rename or delete is being sent.
        binding.viewItinerariesButton.setEnabled(!state.busy);
        if (content) {
            binding.state.getRoot().setVisibility(View.GONE);
            binding.toolbar.setTitle(state.itinerary.getTitle());
            adapter.submit(state.itinerary);
            return;
        }
        binding.toolbar.setTitle(R.string.itinerary_title);
        if (state.status == ItineraryViewModel.State.Status.LOADING) {
            ScreenStates.loading(binding.state, R.string.itinerary_loading);
        } else {
            ScreenStates.error(this, binding.state, R.string.itinerary_error_title, state.error,
                    v -> viewModel.load());
            if (state.error != null && state.error.getKind()
                    == com.keralaexplorer.app.data.result.AppError.Kind.ITINERARY_NOT_FOUND) {
                // Nothing to retry: it was deleted (or is not this user's).
                binding.state.stateAction.setVisibility(View.GONE);
            }
        }
    }

    /**
     * "View My Itineraries": the saved list, with the signed-in home screen beneath it, so Back
     * from the list goes home rather than to the old selection or request form. The task is
     * rebuilt as home → list, as the preferences questionnaire does when it finishes.
     */
    private void openMyItineraries() {
        if (navigating) {
            return;
        }
        navigating = true;
        Intent home = new Intent(this, AccountActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivities(new Intent[] {home, ItineraryListActivity.intent(this)});
        finish();
    }

    private void setActionsEnabled(boolean enabled) {
        for (int id : new int[] {R.id.action_edit, R.id.action_rename, R.id.action_delete}) {
            android.view.MenuItem item = binding.toolbar.getMenu().findItem(id);
            if (item != null) {
                item.setEnabled(enabled);
                item.setVisible(binding.list.getVisibility() == View.VISIBLE);
            }
        }
    }

    @Nullable
    private ItineraryResponse shown() {
        ItineraryViewModel.State state = viewModel.getState().getValue();
        return state == null ? null : state.itinerary;
    }

    private void openEditor() {
        ItineraryResponse itinerary = shown();
        if (itinerary != null) {
            editor.launch(ScheduleEditActivity.intent(this, itinerary.getId()));
        }
    }

    private void showRename() {
        ItineraryResponse itinerary = shown();
        if (itinerary == null) {
            return;
        }
        DialogTextInputBinding input = DialogTextInputBinding.inflate(getLayoutInflater());
        input.inputLayout.setHint(getString(R.string.itinerary_form_name));
        FieldLabels.speakLabelWhenFilled(input.inputLayout);
        input.input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.input.setFilters(new InputFilter[] {
                new InputFilter.LengthFilter(ItineraryForm.MAX_TITLE_LENGTH)});
        input.input.setText(itinerary.getTitle());
        input.input.setSelection(input.input.length());
        dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.itinerary_rename_title)
                .setView(input.getRoot())
                .setPositiveButton(R.string.action_save, null)
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String title = input.input.getText() == null ? ""
                            : input.input.getText().toString().trim();
                    if (title.isEmpty()) {
                        input.inputLayout.setError(getString(R.string.itinerary_problem_title_missing));
                        return;
                    }
                    viewModel.rename(title);
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private void confirmDelete() {
        ItineraryResponse itinerary = shown();
        if (itinerary == null) {
            return;
        }
        dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.itinerary_delete_title)
                .setMessage(getString(R.string.itinerary_delete_message, itinerary.getTitle()))
                .setPositiveButton(R.string.itinerary_delete, (d, which) -> viewModel.delete())
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    /** Instrumented tests: the open dialog, if any. */
    @androidx.annotation.VisibleForTesting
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
