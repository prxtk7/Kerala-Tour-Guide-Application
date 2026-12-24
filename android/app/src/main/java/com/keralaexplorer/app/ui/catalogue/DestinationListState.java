package com.keralaexplorer.app.ui.catalogue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.model.DestinationPageResponse;
import com.keralaexplorer.app.data.model.DestinationSummaryResponse;
import com.keralaexplorer.app.data.repository.DestinationQuery;
import com.keralaexplorer.app.data.result.AppError;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Immutable state of the destination list (FR-020 – FR-022). Transitions return new states. */
public final class DestinationListState {

    public enum Status {
        /** First page in flight. */
        LOADING,
        /** At least one destination. */
        CONTENT,
        /** No filter or search, and the catalogue has no active destinations. */
        EMPTY_CATALOGUE,
        /** The search or filters matched nothing. */
        NO_RESULTS,
        /** The first page failed; retry available. */
        ERROR
    }

    /** State of the row after the last item while more pages exist. */
    public enum Footer {
        NONE,
        LOADING_MORE,
        LOAD_MORE_ERROR
    }

    @NonNull
    private final Status status;
    @NonNull
    private final DestinationQuery query;
    @NonNull
    private final List<DestinationSummaryResponse> items;
    private final int loadedPage;
    private final int totalPages;
    private final int totalItems;
    @Nullable
    private final AppError error;
    @NonNull
    private final Footer footer;

    private DestinationListState(@NonNull Status status, @NonNull DestinationQuery query,
                                 @NonNull List<DestinationSummaryResponse> items, int loadedPage,
                                 int totalPages, int totalItems, @Nullable AppError error,
                                 @NonNull Footer footer) {
        this.status = status;
        this.query = query;
        this.items = Collections.unmodifiableList(items);
        this.loadedPage = loadedPage;
        this.totalPages = totalPages;
        this.totalItems = totalItems;
        this.error = error;
        this.footer = footer;
    }

    @NonNull
    public static DestinationListState loading(@NonNull DestinationQuery query) {
        return new DestinationListState(Status.LOADING, query, Collections.emptyList(), 0, 0, 0,
                null, Footer.NONE);
    }

    /** Applies page 1 of {@link #getQuery()}. */
    @NonNull
    public DestinationListState withFirstPage(@NonNull DestinationPageResponse page) {
        List<DestinationSummaryResponse> items = new ArrayList<>(page.getItems());
        Status next;
        if (!items.isEmpty()) {
            next = Status.CONTENT;
        } else {
            next = query.isNarrowed() ? Status.NO_RESULTS : Status.EMPTY_CATALOGUE;
        }
        return new DestinationListState(next, query, items, 1, page.getTotalPages(),
                page.getTotalItems(), null, Footer.NONE);
    }

    @NonNull
    public DestinationListState withFirstPageError(@NonNull AppError error) {
        return new DestinationListState(Status.ERROR, query, Collections.emptyList(), 0, 0, 0,
                error, Footer.NONE);
    }

    /**
     * False only when the server has confirmed an empty catalogue (an unnarrowed first page with
     * no items): there is nothing to search or filter. Loading, errors, content and "no results"
     * keep search and filters available.
     */
    public boolean allowsSearchAndFilters() {
        return status != Status.EMPTY_CATALOGUE;
    }

    /** True when another page exists and none is loading. */
    public boolean canLoadMore() {
        return status == Status.CONTENT && footer != Footer.LOADING_MORE && loadedPage < totalPages;
    }

    @NonNull
    public DestinationListState loadingMore() {
        return new DestinationListState(status, query, items, loadedPage, totalPages, totalItems,
                null, Footer.LOADING_MORE);
    }

    /** Appends page {@link #getNextPage()}, skipping IDs already shown (an import may shift rows). */
    @NonNull
    public DestinationListState withNextPage(@NonNull DestinationPageResponse page) {
        List<DestinationSummaryResponse> merged = new ArrayList<>(items);
        Set<Long> seen = new HashSet<>();
        for (DestinationSummaryResponse item : items) {
            seen.add(item.getId());
        }
        for (DestinationSummaryResponse item : page.getItems()) {
            if (seen.add(item.getId())) {
                merged.add(item);
            }
        }
        int pages = page.getItems().isEmpty() ? loadedPage : page.getTotalPages();
        return new DestinationListState(status, query, merged, loadedPage + 1, pages,
                page.getTotalItems(), null, Footer.NONE);
    }

    @NonNull
    public DestinationListState withNextPageError(@NonNull AppError error) {
        return new DestinationListState(status, query, items, loadedPage, totalPages, totalItems,
                error, Footer.LOAD_MORE_ERROR);
    }

    @NonNull
    public Status getStatus() {
        return status;
    }

    @NonNull
    public DestinationQuery getQuery() {
        return query;
    }

    @NonNull
    public List<DestinationSummaryResponse> getItems() {
        return items;
    }

    public int getNextPage() {
        return loadedPage + 1;
    }

    public int getTotalItems() {
        return totalItems;
    }

    /** The first-page error ({@link Status#ERROR}) or the load-more error. */
    @Nullable
    public AppError getError() {
        return error;
    }

    @NonNull
    public Footer getFooter() {
        return footer;
    }
}
