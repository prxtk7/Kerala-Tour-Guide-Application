package com.keralaexplorer.app.ui.itinerary;

import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.widget.TextViewCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.ItinerarySummary;
import com.keralaexplorer.app.databinding.ActivityItineraryListBinding;
import com.keralaexplorer.app.databinding.ItemItineraryFooterBinding;
import com.keralaexplorer.app.databinding.ItemItinerarySummaryBinding;
import com.keralaexplorer.app.ui.common.ScreenLayout;
import com.keralaexplorer.app.ui.selection.SelectionActivity;

import java.util.Collections;
import java.util.List;

/** The user's saved itineraries (FR-060), newest first; each opens its day view (FR-061). */
public class ItineraryListActivity extends AppCompatActivity {

    private ActivityItineraryListBinding binding;
    private ItineraryListViewModel viewModel;
    private Adapter adapter;
    private boolean navigating;

    @NonNull
    public static Intent intent(@NonNull Context context) {
        return new Intent(context, ItineraryListActivity.class);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityItineraryListBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        adapter = new Adapter();
        binding.list.setLayoutManager(new LinearLayoutManager(this));
        binding.list.setAdapter(adapter);
        viewModel = new ViewModelProvider(this).get(ItineraryListViewModel.class);
        viewModel.getState().observe(this, this::render);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Itineraries are created, renamed and deleted on other screens.
        viewModel.refresh();
    }

    private void render(@NonNull ItineraryListViewModel.State state) {
        if (state.status == ItineraryListViewModel.State.Status.SIGNED_OUT) {
            if (!navigating) {
                navigating = true;
                ScreenStates.openLogin(this);
            }
            return;
        }
        boolean content = state.status == ItineraryListViewModel.State.Status.CONTENT;
        binding.list.setVisibility(content ? View.VISIBLE : View.GONE);
        binding.state.getRoot().setVisibility(content ? View.GONE : View.VISIBLE);
        adapter.submit(content ? state.items : Collections.emptyList(),
                content ? state.footer : ItineraryListViewModel.State.Footer.NONE, state.hasMore);
        switch (state.status) {
            case LOADING:
                ScreenStates.loading(binding.state, R.string.itineraries_loading);
                break;
            case EMPTY:
                ScreenStates.message(binding.state, R.string.itineraries_empty_title,
                        getString(R.string.itineraries_empty_message),
                        R.string.itineraries_open_selection,
                        v -> startActivity(SelectionActivity.intent(this)));
                break;
            case ERROR:
                ScreenStates.error(this, binding.state, R.string.itineraries_error_title,
                        state.error, v -> viewModel.refresh());
                break;
            default:
                break;
        }
    }

    private static final int TYPE_ITEM = 0;
    private static final int TYPE_FOOTER = 1;

    private final class Adapter extends RecyclerView.Adapter<Holder> {

        @NonNull
        private List<ItinerarySummary> items = Collections.emptyList();
        @NonNull
        private ItineraryListViewModel.State.Footer footer =
                ItineraryListViewModel.State.Footer.NONE;
        private boolean hasMore;

        void submit(@NonNull List<ItinerarySummary> items,
                    @NonNull ItineraryListViewModel.State.Footer footer, boolean hasMore) {
            long[] before = keys();
            this.items = items;
            this.footer = footer;
            this.hasMore = hasMore;
            KeyDiff.dispatch(this, before, keys());
        }

        /** Summary IDs, then the footer as -1. */
        private long[] keys() {
            long[] keys = new long[getItemCount()];
            for (int i = 0; i < items.size(); i++) {
                keys[i] = items.get(i).getId();
            }
            if (showsFooter()) {
                keys[items.size()] = -1;
            }
            return keys;
        }

        private boolean showsFooter() {
            return hasMore || footer != ItineraryListViewModel.State.Footer.NONE;
        }

        @Override
        public int getItemCount() {
            return items.size() + (showsFooter() ? 1 : 0);
        }

        @Override
        public int getItemViewType(int position) {
            return position < items.size() ? TYPE_ITEM : TYPE_FOOTER;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            return new Holder(viewType == TYPE_ITEM
                    ? ItemItinerarySummaryBinding.inflate(inflater, parent, false)
                    : ItemItineraryFooterBinding.inflate(inflater, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            Resources res = getResources();
            if (holder.binding instanceof ItemItineraryFooterBinding) {
                ItemItineraryFooterBinding b = (ItemItineraryFooterBinding) holder.binding;
                boolean failed = footer == ItineraryListViewModel.State.Footer.FAILED;
                b.progress.setVisibility(failed ? View.GONE : View.VISIBLE);
                b.message.setVisibility(failed ? View.VISIBLE : View.GONE);
                b.retry.setVisibility(failed ? View.VISIBLE : View.GONE);
                b.retry.setOnClickListener(v -> viewModel.loadMore());
                if (!failed) {
                    // Reaching the end of the list loads the next page.
                    binding.list.post(viewModel::loadMore);
                }
                return;
            }
            ItinerarySummary item = items.get(position);
            ItemItinerarySummaryBinding b = (ItemItinerarySummaryBinding) holder.binding;
            b.title.setText(item.getTitle());
            b.dates.setText(res.getString(R.string.itinerary_meta,
                    res.getString(R.string.itinerary_dates,
                            ItineraryText.shortDate(item.getStartDate()),
                            ItineraryText.shortDate(item.getEndDate())),
                    res.getString(ItineraryLabels.tripStyle(item.getTripStyle()))));
            b.counts.setText(res.getString(R.string.itinerary_stop_counts,
                    item.getScheduledStops(), item.getUnscheduledStops()));
            b.feasibility.setText(ItineraryLabels.feasibilityTitle(item.getFeasibilityStatus()));
            TextViewCompat.setCompoundDrawablesRelativeWithIntrinsicBounds(b.feasibility,
                    ItineraryLabels.feasibilityIcon(item.getFeasibilityStatus()), 0, 0, 0);
            b.card.setOnClickListener(v -> startActivity(
                    ItineraryActivity.intent(ItineraryListActivity.this, item.getId())));
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        @NonNull
        final ViewBinding binding;

        Holder(@NonNull ViewBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
