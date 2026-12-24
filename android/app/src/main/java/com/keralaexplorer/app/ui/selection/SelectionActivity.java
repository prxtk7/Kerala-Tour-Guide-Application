package com.keralaexplorer.app.ui.selection;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.snackbar.Snackbar;
import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.data.selection.SelectionStore;
import com.keralaexplorer.app.databinding.ActivitySelectionBinding;
import com.keralaexplorer.app.databinding.ItemSelectedDestinationBinding;
import com.keralaexplorer.app.ui.catalogue.DestinationDetailActivity;
import com.keralaexplorer.app.ui.common.ErrorMessages;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;
import com.keralaexplorer.app.ui.common.ScreenLayout;
import com.keralaexplorer.app.ui.itinerary.ItineraryFormActivity;

import java.util.Collections;

/**
 * The trip selection (FR-040): what the user picked, in the order they picked it, with a count
 * out of {@value SelectionStore#MAX_DESTINATIONS}. Each entry opens its details or can be
 * removed. Signed-in users create an itinerary from it (FR-050).
 */
public class SelectionActivity extends AppCompatActivity {

    private ActivitySelectionBinding binding;
    private SelectionViewModel viewModel;
    private RowAdapter adapter;

    @NonNull
    public static Intent intent(@NonNull Context context) {
        return new Intent(context, SelectionActivity.class);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySelectionBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        adapter = new RowAdapter();
        binding.list.setLayoutManager(new LinearLayoutManager(this));
        binding.list.setAdapter(adapter);
        binding.stateAction.setOnClickListener(v -> viewModel.load());
        binding.createButton.setOnClickListener(
                v -> startActivity(ItineraryFormActivity.intent(this)));

        viewModel = new ViewModelProvider(this).get(SelectionViewModel.class);
        viewModel.getState().observe(this, this::render);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Other screens add and remove destinations.
        viewModel.refresh();
    }

    private void render(@NonNull SelectionViewModel.State state) {
        int count = state.status == SelectionViewModel.State.Status.CONTENT ? state.rows.size() : 0;
        binding.toolbar.setSubtitle(state.status == SelectionViewModel.State.Status.LOADING
                || state.status == SelectionViewModel.State.Status.ERROR
                ? null : getString(R.string.selection_count, count));
        boolean content = state.status == SelectionViewModel.State.Status.CONTENT;
        binding.list.setVisibility(content ? View.VISIBLE : View.GONE);
        binding.stateGroup.setVisibility(content ? View.GONE : View.VISIBLE);
        adapter.submitList(content ? state.rows : Collections.emptyList());
        renderCreate(content ? state : null);
        if (content) {
            return;
        }
        binding.progress.setVisibility(state.status == SelectionViewModel.State.Status.LOADING
                ? View.VISIBLE : View.GONE);
        binding.stateMessage.setVisibility(View.GONE);
        binding.stateHint.setVisibility(View.GONE);
        binding.stateAction.setVisibility(View.GONE);
        switch (state.status) {
            case LOADING:
                binding.stateTitle.setText(R.string.selection_loading);
                break;
            case EMPTY:
                binding.stateTitle.setText(R.string.selection_empty_title);
                binding.stateMessage.setText(R.string.selection_empty_message);
                binding.stateMessage.setVisibility(View.VISIBLE);
                break;
            case ERROR:
            default:
                AppError error = state.error;
                binding.stateTitle.setText(R.string.selection_error_title);
                binding.stateMessage.setText(error == null ? getString(R.string.error_unexpected)
                        : ErrorMessages.describe(getResources(), error));
                binding.stateMessage.setVisibility(View.VISIBLE);
                if (error != null && error.getKind() == AppError.Kind.UNREACHABLE
                        && LocalNetworkPermission.isMissing(this)) {
                    binding.stateHint.setText(R.string.local_network_settings_hint);
                    binding.stateHint.setVisibility(View.VISIBLE);
                }
                binding.stateAction.setVisibility(View.VISIBLE);
                break;
        }
    }

    /** The "Create itinerary" action: signed-in users with at least one listed destination. */
    private void renderCreate(@Nullable SelectionViewModel.State state) {
        if (state == null) {
            binding.createBar.setVisibility(View.GONE);
            return;
        }
        binding.createBar.setVisibility(View.VISIBLE);
        boolean signedIn = AppContainer.get().getItineraryRepository().hasSession();
        boolean anyAvailable = false;
        for (SelectionRow row : state.rows) {
            anyAvailable |= row.isAvailable();
        }
        binding.createButton.setVisibility(signedIn ? View.VISIBLE : View.GONE);
        binding.createButton.setEnabled(signedIn && anyAvailable);
        int note = !signedIn ? R.string.selection_create_guest
                : !anyAvailable ? R.string.selection_create_none_available : 0;
        binding.createNote.setVisibility(note == 0 ? View.GONE : View.VISIBLE);
        if (note != 0) {
            binding.createNote.setText(note);
        }
    }

    @NonNull
    private String label(@NonNull SelectionRow row) {
        return row.getName() != null ? row.getName()
                : getString(R.string.selection_unavailable_name, row.getId());
    }

    private void remove(@NonNull SelectionRow row) {
        viewModel.remove(row.getId());
        Snackbar.make(binding.getRoot(), getString(R.string.selection_removed, label(row)),
                Snackbar.LENGTH_SHORT).show();
    }

    private static final DiffUtil.ItemCallback<SelectionRow> DIFF =
            new DiffUtil.ItemCallback<SelectionRow>() {
                @Override
                public boolean areItemsTheSame(@NonNull SelectionRow a, @NonNull SelectionRow b) {
                    return a.getId() == b.getId();
                }

                @Override
                public boolean areContentsTheSame(@NonNull SelectionRow a, @NonNull SelectionRow b) {
                    return a.equals(b);
                }
            };

    private final class RowAdapter extends ListAdapter<SelectionRow, RowHolder> {

        RowAdapter() {
            super(DIFF);
        }

        @NonNull
        @Override
        public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new RowHolder(ItemSelectedDestinationBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull RowHolder holder, int position) {
            SelectionRow row = getItem(position);
            ItemSelectedDestinationBinding b = holder.binding;
            String label = label(row);
            b.name.setText(label);
            b.note.setVisibility(row.isAvailable() ? View.GONE : View.VISIBLE);
            // A destination that is no longer listed has no details to open.
            b.details.setOnClickListener(row.isAvailable()
                    ? v -> startActivity(DestinationDetailActivity.intent(
                            SelectionActivity.this, row.getId(), row.getName()))
                    : null);
            b.details.setClickable(row.isAvailable());
            b.details.setFocusable(row.isAvailable());
            b.details.setContentDescription(row.isAvailable()
                    ? getString(R.string.selection_open_item, label) : null);
            b.removeButton.setContentDescription(getString(R.string.selection_remove_item, label));
            b.removeButton.setOnClickListener(v -> remove(row));
        }
    }

    private static final class RowHolder extends RecyclerView.ViewHolder {
        final ItemSelectedDestinationBinding binding;

        RowHolder(@NonNull ItemSelectedDestinationBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
