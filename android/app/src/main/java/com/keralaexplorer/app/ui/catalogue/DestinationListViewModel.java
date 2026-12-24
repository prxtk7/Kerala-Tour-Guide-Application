package com.keralaexplorer.app.ui.catalogue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.repository.CatalogueRepository;
import com.keralaexplorer.app.data.repository.DestinationQuery;
import com.keralaexplorer.app.data.repository.PreferencesRepository;
import com.keralaexplorer.app.data.result.AppError;

import java.util.Collections;
import java.util.List;

import okhttp3.ResponseBody;
import retrofit2.Call;

/**
 * Destination list with search, district/category filters (FR-020 – FR-022) and, for signed-in
 * users, "For you" (FR-024). A new query cancels the request in flight; late results of an older
 * query are ignored.
 */
public class DestinationListViewModel extends ViewModel {

    /** "For you" filter status. */
    public enum ForYou {
        OFF,
        /** Reading the preferred categories. */
        CHECKING,
        ON,
        /** The user has no preferred categories; the list is not narrowed. */
        NO_CATEGORIES,
        /** The preferences could not be read; the list is not narrowed. */
        FAILED
    }

    /** Immutable "For you" state. */
    public static final class ForYouState {
        static final ForYouState OFF = new ForYouState(ForYou.OFF, null);

        @NonNull
        private final ForYou status;
        @Nullable
        private final AppError error;

        ForYouState(@NonNull ForYou status, @Nullable AppError error) {
            this.status = status;
            this.error = error;
        }

        @NonNull
        public ForYou getStatus() {
            return status;
        }

        /** Set when {@link ForYou#FAILED}. */
        @Nullable
        public AppError getError() {
            return error;
        }

        /** The chip shows as on while checking and while applied. */
        public boolean isChipChecked() {
            return status == ForYou.CHECKING || status == ForYou.ON;
        }
    }

    private final CatalogueRepository repository;
    @Nullable
    private final PreferencesRepository preferencesRepository;
    private final MutableLiveData<ForYouState> forYou = new MutableLiveData<>(ForYouState.OFF);
    @Nullable
    private Call<ResponseBody> forYouCall;
    private int forYouGeneration;
    private final MutableLiveData<DestinationListState> state =
            new MutableLiveData<>(DestinationListState.loading(DestinationQuery.ALL));
    private final MutableLiveData<List<CodeName>> districts =
            new MutableLiveData<>(Collections.emptyList());
    private final MutableLiveData<List<CodeName>> categories =
            new MutableLiveData<>(Collections.emptyList());

    @Nullable
    private Call<ResponseBody> inFlight;
    private int generation;
    private boolean started;
    private volatile boolean districtsLoaded;
    private volatile boolean categoriesLoaded;
    private volatile boolean districtsPending;
    private volatile boolean categoriesPending;

    public DestinationListViewModel() {
        this(AppContainer.get().getCatalogueRepository(),
                AppContainer.get().getPreferencesRepository());
    }

    DestinationListViewModel(@NonNull CatalogueRepository repository,
                             @Nullable PreferencesRepository preferencesRepository) {
        this.repository = repository;
        this.preferencesRepository = preferencesRepository;
    }

    @NonNull
    public LiveData<ForYouState> getForYou() {
        return forYou;
    }

    @NonNull
    public LiveData<DestinationListState> getState() {
        return state;
    }

    @NonNull
    public LiveData<List<CodeName>> getDistricts() {
        return districts;
    }

    @NonNull
    public LiveData<List<CodeName>> getCategories() {
        return categories;
    }

    /** Loads filters and the first page once; later calls (e.g. after rotation) do nothing. */
    public void startIfNeeded() {
        if (!started) {
            started = true;
            load(DestinationQuery.ALL);
        }
    }

    @NonNull
    public DestinationQuery currentQuery() {
        DestinationListState current = state.getValue();
        return current == null ? DestinationQuery.ALL : current.getQuery();
    }

    /** Applies normalised, already validated search text ({@code ""} clears the search). */
    public void search(@NonNull String text) {
        load(currentQuery().withText(text));
    }

    public void filterByDistrict(@Nullable String code) {
        load(currentQuery().withDistrict(code));
    }

    /** A single category filter; turns "For you" off (the two replace each other). */
    public void filterByCategory(@Nullable String code) {
        cancelForYou();
        forYou.setValue(ForYouState.OFF);
        load(currentQuery().withCategory(code));
    }

    /** Removes search text and filters, including "For you". */
    public void clearAll() {
        cancelForYou();
        forYou.setValue(ForYouState.OFF);
        load(DestinationQuery.ALL);
    }

    /**
     * Turns "For you" on or off (FR-024). On: reads the preferred categories, then narrows the
     * list to them ({@code category} values, matched with OR); without preferred categories, or
     * if they cannot be read, the list stays as it is and the state says why. Main thread.
     */
    public void setForYou(boolean on) {
        cancelForYou();
        if (!on || preferencesRepository == null) {
            forYou.setValue(ForYouState.OFF);
            if (currentQuery().isForYou()) {
                load(currentQuery().withForYou(Collections.emptyList()));
            }
            return;
        }
        int requestGeneration = ++forYouGeneration;
        forYou.setValue(new ForYouState(ForYou.CHECKING, null));
        forYouCall = preferencesRepository.getPreferences(result -> {
            if (requestGeneration != forYouGeneration) {
                return;
            }
            forYouCall = null;
            if (!result.isSuccess()) {
                forYou.setValue(new ForYouState(ForYou.FAILED, result.getError()));
                return;
            }
            List<String> codes = result.getValue().getPreferredCategoryCodes();
            if (codes.isEmpty()) {
                forYou.setValue(new ForYouState(ForYou.NO_CATEGORIES, null));
                if (currentQuery().isForYou()) {
                    load(currentQuery().withForYou(Collections.emptyList()));
                }
                return;
            }
            forYou.setValue(new ForYouState(ForYou.ON, null));
            if (!codes.equals(currentQuery().getForYouCategoryCodes())) {
                load(currentQuery().withForYou(codes));
            }
        });
    }

    /**
     * Re-reads the preferred categories when "For you" is on or waiting for categories, e.g.
     * after the user changed preferences; the list reloads only if they changed.
     */
    public void refreshForYou() {
        ForYouState current = forYou.getValue();
        if (current != null && (current.getStatus() == ForYou.ON
                || current.getStatus() == ForYou.NO_CATEGORIES)) {
            setForYou(true);
        }
    }

    private void cancelForYou() {
        forYouGeneration++;
        if (forYouCall != null) {
            forYouCall.cancel();
            forYouCall = null;
        }
    }

    /** Reloads the first page of the current query, and filter options that failed. */
    public void retry() {
        load(currentQuery());
    }

    /** Loads the next page when one exists and none is loading. Main thread. */
    public void loadMore() {
        DestinationListState current = state.getValue();
        if (current == null || !current.canLoadMore()) {
            return;
        }
        DestinationListState loading = current.loadingMore();
        state.setValue(loading);
        int requestGeneration = generation;
        inFlight = repository.getDestinations(loading.getQuery(), loading.getNextPage(), result -> {
            if (requestGeneration != generation) {
                return;
            }
            DestinationListState latest = state.getValue();
            if (latest == null) {
                return;
            }
            state.postValue(result.isSuccess()
                    ? latest.withNextPage(result.getValue())
                    : latest.withNextPageError(result.getError()));
        });
    }

    private void load(@NonNull DestinationQuery query) {
        loadFilterOptions();
        cancelInFlight();
        int requestGeneration = ++generation;
        DestinationListState loading = DestinationListState.loading(query);
        state.setValue(loading);
        inFlight = repository.getDestinations(query, 1, result -> {
            if (requestGeneration != generation) {
                return;
            }
            state.postValue(result.isSuccess()
                    ? loading.withFirstPage(result.getValue())
                    : loading.withFirstPageError(result.getError()));
        });
    }

    /**
     * District and category options. Each is requested once at a time; a failure leaves that
     * filter empty until the next load or retry. Retrofit delivers callbacks on the main thread.
     */
    private void loadFilterOptions() {
        if (!districtsLoaded && !districtsPending) {
            districtsPending = true;
            repository.getDistricts(result -> {
                districtsPending = false;
                if (result.isSuccess()) {
                    districtsLoaded = true;
                    districts.postValue(result.getValue());
                }
            });
        }
        if (!categoriesLoaded && !categoriesPending) {
            categoriesPending = true;
            repository.getCategories(result -> {
                categoriesPending = false;
                if (result.isSuccess()) {
                    categoriesLoaded = true;
                    categories.postValue(result.getValue());
                }
            });
        }
    }

    @Override
    protected void onCleared() {
        cancelInFlight();
        cancelForYou();
    }

    private void cancelInFlight() {
        if (inFlight != null) {
            inFlight.cancel();
            inFlight = null;
        }
    }
}
