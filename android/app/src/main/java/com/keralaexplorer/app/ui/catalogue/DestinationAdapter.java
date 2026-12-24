package com.keralaexplorer.app.ui.catalogue;

import android.content.res.Resources;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.DestinationSummaryResponse;
import com.keralaexplorer.app.databinding.ItemDestinationBinding;

import java.util.Objects;

/**
 * Destination summaries; optional fields are hidden when absent (FR-025). Each row has a checkbox
 * that adds the destination to, or removes it from, the trip selection (FR-040).
 */
final class DestinationAdapter
        extends ListAdapter<DestinationSummaryResponse, DestinationAdapter.Holder> {

    interface OnDestinationClick {
        void onClick(@NonNull DestinationSummaryResponse destination);
    }

    /** Selection state and changes of the trip selection. */
    interface SelectionCallbacks {
        boolean isSelected(long id);

        /** Applies the user's change; returns whether the destination is selected afterwards. */
        boolean onSelectionChanged(@NonNull View anchor,
                                   @NonNull DestinationSummaryResponse destination,
                                   boolean selected);
    }

    private static final DiffUtil.ItemCallback<DestinationSummaryResponse> DIFF =
            new DiffUtil.ItemCallback<DestinationSummaryResponse>() {
                @Override
                public boolean areItemsTheSame(@NonNull DestinationSummaryResponse a,
                                               @NonNull DestinationSummaryResponse b) {
                    return a.getId() == b.getId();
                }

                @Override
                public boolean areContentsTheSame(@NonNull DestinationSummaryResponse a,
                                                  @NonNull DestinationSummaryResponse b) {
                    return Objects.equals(a.getName(), b.getName())
                            && Objects.equals(a.getShortDescription(), b.getShortDescription())
                            && Objects.equals(a.getVisitMinutes(), b.getVisitMinutes())
                            && Objects.equals(a.getOpeningHoursStatus(), b.getOpeningHoursStatus())
                            && Objects.equals(DestinationText.name(a.getDistrict()),
                            DestinationText.name(b.getDistrict()))
                            && Objects.equals(DestinationText.name(a.getPrimaryCategory()),
                            DestinationText.name(b.getPrimaryCategory()));
                }
            };

    @NonNull
    private final OnDestinationClick onClick;
    @NonNull
    private final SelectionCallbacks selection;

    DestinationAdapter(@NonNull OnDestinationClick onClick, @NonNull SelectionCallbacks selection) {
        super(DIFF);
        this.onClick = onClick;
        this.selection = selection;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemDestinationBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        DestinationSummaryResponse item = getItem(position);
        ItemDestinationBinding b = holder.binding;
        Resources res = b.getRoot().getResources();
        b.name.setText(item.getName());
        setOrHide(b.shortDescription, DestinationFacts.text(item.getShortDescription()));
        setOrHide(b.meta, DestinationText.meta(res, item));
        String duration = DestinationText.duration(res, item.getVisitMinutes());
        setOrHide(b.visit, duration == null ? null
                : res.getString(R.string.catalogue_visit_about, duration));
        setOrHide(b.hoursNote, DestinationText.hoursNote(res, item.getOpeningHoursStatus()));
        b.card.setOnClickListener(v -> onClick.onClick(item));

        b.selectCheck.setOnCheckedChangeListener(null);
        b.selectCheck.setChecked(selection.isSelected(item.getId()));
        b.selectCheck.setContentDescription(
                res.getString(R.string.selection_select_item, item.getName()));
        b.selectCheck.setOnCheckedChangeListener((button, checked) -> {
            boolean selected = selection.onSelectionChanged(b.getRoot(), item, checked);
            if (selected != checked) {
                // Refused (selection full): show the real state.
                button.setChecked(selected);
            }
        });
    }

    private static void setOrHide(@NonNull TextView view, @Nullable String text) {
        view.setText(text);
        view.setVisibility(text == null ? View.GONE : View.VISIBLE);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ItemDestinationBinding binding;

        Holder(@NonNull ItemDestinationBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
