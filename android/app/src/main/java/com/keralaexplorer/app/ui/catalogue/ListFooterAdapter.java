package com.keralaexplorer.app.ui.catalogue;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.keralaexplorer.app.databinding.ItemListFooterBinding;

/** Zero or one row after the list: next page loading, or its error with retry. */
final class ListFooterAdapter extends RecyclerView.Adapter<ListFooterAdapter.Holder> {

    @NonNull
    private final Runnable onRetry;
    @NonNull
    private DestinationListState.Footer footer = DestinationListState.Footer.NONE;

    ListFooterAdapter(@NonNull Runnable onRetry) {
        this.onRetry = onRetry;
    }

    void setFooter(@NonNull DestinationListState.Footer next) {
        if (next == footer) {
            return;
        }
        boolean wasShown = footer != DestinationListState.Footer.NONE;
        boolean isShown = next != DestinationListState.Footer.NONE;
        footer = next;
        if (wasShown && !isShown) {
            notifyItemRemoved(0);
        } else if (!wasShown && isShown) {
            notifyItemInserted(0);
        } else {
            notifyItemChanged(0);
        }
    }

    @Override
    public int getItemCount() {
        return footer == DestinationListState.Footer.NONE ? 0 : 1;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemListFooterBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        boolean loading = footer == DestinationListState.Footer.LOADING_MORE;
        holder.binding.footerProgress.setVisibility(loading ? View.VISIBLE : View.GONE);
        holder.binding.footerMessage.setVisibility(loading ? View.GONE : View.VISIBLE);
        holder.binding.footerRetry.setVisibility(loading ? View.GONE : View.VISIBLE);
        holder.binding.footerRetry.setOnClickListener(v -> onRetry.run());
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ItemListFooterBinding binding;

        Holder(@NonNull ItemListFooterBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
