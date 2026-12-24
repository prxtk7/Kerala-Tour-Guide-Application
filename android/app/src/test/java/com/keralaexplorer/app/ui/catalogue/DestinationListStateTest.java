package com.keralaexplorer.app.ui.catalogue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.keralaexplorer.app.data.model.DestinationPageResponse;
import com.keralaexplorer.app.data.repository.DestinationQuery;
import com.keralaexplorer.app.data.result.AppError;

import org.junit.Test;

/** Empty catalogue vs no results, pagination and errors (FR-020 – FR-022). Synthetic data. */
public class DestinationListStateTest {

    private static DestinationPageResponse page(int page, int totalPages, int totalItems, long... ids) {
        StringBuilder items = new StringBuilder();
        for (long id : ids) {
            if (items.length() > 0) {
                items.append(',');
            }
            items.append("{\"id\":").append(id).append(",\"name\":\"Synthetic ").append(id).append("\"}");
        }
        return new Gson().fromJson("{\"items\":[" + items + "],\"page\":" + page
                + ",\"page_size\":2,\"total_items\":" + totalItems + ",\"total_pages\":" + totalPages
                + "}", DestinationPageResponse.class);
    }

    @Test
    public void emptyPageWithoutQuery_isEmptyCatalogue() {
        DestinationListState state = DestinationListState.loading(DestinationQuery.ALL)
                .withFirstPage(page(1, 0, 0));
        assertEquals(DestinationListState.Status.EMPTY_CATALOGUE, state.getStatus());
    }

    @Test
    public void emptyPageWithSearchOrFilter_isNoResults() {
        assertEquals(DestinationListState.Status.NO_RESULTS, DestinationListState
                .loading(DestinationQuery.ALL.withText("fort")).withFirstPage(page(1, 0, 0)).getStatus());
        assertEquals(DestinationListState.Status.NO_RESULTS, DestinationListState
                .loading(DestinationQuery.ALL.withDistrict("IDUKKI")).withFirstPage(page(1, 0, 0))
                .getStatus());
        assertEquals(DestinationListState.Status.NO_RESULTS, DestinationListState
                .loading(DestinationQuery.ALL.withCategory("TEST")).withFirstPage(page(1, 0, 0))
                .getStatus());
    }

    @Test
    public void searchAndFilters_areUnavailableOnlyForAConfirmedEmptyCatalogue() {
        DestinationListState loading = DestinationListState.loading(DestinationQuery.ALL);
        assertTrue("loading is not an empty catalogue", loading.allowsSearchAndFilters());
        assertTrue("an error is not an empty catalogue",
                loading.withFirstPageError(AppError.unreachable()).allowsSearchAndFilters());
        assertTrue("content", loading.withFirstPage(page(1, 1, 1, 1)).allowsSearchAndFilters());
        assertTrue("no results in a narrowed query", DestinationListState
                .loading(DestinationQuery.ALL.withText("munnar")).withFirstPage(page(1, 0, 0))
                .allowsSearchAndFilters());
        assertFalse("confirmed empty catalogue",
                loading.withFirstPage(page(1, 0, 0)).allowsSearchAndFilters());
    }

    @Test
    public void firstPageError_forTheUnnarrowedQuery_isNotAnEmptyCatalogue() {
        DestinationListState state = DestinationListState.loading(DestinationQuery.ALL)
                .withFirstPageError(AppError.unreachable());
        assertEquals(DestinationListState.Status.ERROR, state.getStatus());
        assertTrue(state.getItems().isEmpty());
    }

    @Test
    public void pages_appendUntilTheLast_withoutDuplicates() {
        DestinationListState first = DestinationListState.loading(DestinationQuery.ALL)
                .withFirstPage(page(1, 2, 3, 1, 2));
        assertEquals(DestinationListState.Status.CONTENT, first.getStatus());
        assertTrue(first.canLoadMore());
        assertEquals(2, first.getNextPage());

        DestinationListState loading = first.loadingMore();
        assertFalse(loading.canLoadMore());
        assertEquals(DestinationListState.Footer.LOADING_MORE, loading.getFooter());

        DestinationListState second = loading.withNextPage(page(2, 2, 3, 2, 3));
        assertEquals(3, second.getItems().size());
        assertFalse(second.canLoadMore());
        assertEquals(DestinationListState.Footer.NONE, second.getFooter());
    }

    @Test
    public void nextPageError_keepsItems_andAllowsRetry() {
        DestinationListState failed = DestinationListState.loading(DestinationQuery.ALL)
                .withFirstPage(page(1, 2, 3, 1, 2)).loadingMore()
                .withNextPageError(AppError.unreachable());
        assertEquals(2, failed.getItems().size());
        assertEquals(DestinationListState.Footer.LOAD_MORE_ERROR, failed.getFooter());
        assertTrue(failed.canLoadMore());
    }

    @Test
    public void firstPageError_isErrorState() {
        DestinationListState state = DestinationListState.loading(DestinationQuery.ALL)
                .withFirstPageError(AppError.unreachable());
        assertEquals(DestinationListState.Status.ERROR, state.getStatus());
        assertEquals(AppError.Kind.UNREACHABLE, state.getError().getKind());
        assertFalse(state.canLoadMore());
    }

    @Test
    public void emptyNextPage_stopsPaging() {
        DestinationListState state = DestinationListState.loading(DestinationQuery.ALL)
                .withFirstPage(page(1, 3, 5, 1, 2)).loadingMore().withNextPage(page(2, 3, 5));
        assertFalse(state.canLoadMore());
    }
}
