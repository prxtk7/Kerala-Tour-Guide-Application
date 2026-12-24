package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.model.ItineraryPageResponse;
import com.keralaexplorer.app.data.model.ItinerarySummary;
import com.keralaexplorer.app.data.repository.ItineraryRepository;
import com.keralaexplorer.app.data.result.AppError;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import okhttp3.ResponseBody;
import retrofit2.Call;

/** The user's saved itineraries, newest first, page by page (FR-060). */
public class ItineraryListViewModel extends ViewModel {

    /** Immutable screen state. */
    public static final class State {
        public enum Status { LOADING, EMPTY, CONTENT, ERROR, SIGNED_OUT }

        public enum Footer { NONE, LOADING, FAILED }

        @NonNull
        public final Status status;
        @NonNull
        public final List<ItinerarySummary> items;
        @NonNull
        public final Footer footer;
        public final boolean hasMore;
        @Nullable
        public final AppError error;

        State(@NonNull Status status, @NonNull List<ItinerarySummary> items,
              @NonNull Footer footer, boolean hasMore, @Nullable AppError error) {
            this.status = status;
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
            this.footer = footer;
            this.hasMore = hasMore;
            this.error = error;
        }
    }

    private final ItineraryRepository repository;
    private final MutableLiveData<State> state = new MutableLiveData<>(new State(
            State.Status.LOADING, Collections.emptyList(), State.Footer.NONE, false, null));
    private final List<ItinerarySummary> loaded = new ArrayList<>();
    private int loadedPage;
    private int totalPages;
    @Nullable
    private Call<ResponseBody> inFlight;

    public ItineraryListViewModel() {
        this(AppContainer.get().getItineraryRepository());
    }

    ItineraryListViewModel(@NonNull ItineraryRepository repository) {
        this.repository = repository;
    }

    @NonNull
    public LiveData<State> getState() {
        return state;
    }

    /** Loads the first page again: on start, on resume and on retry. */
    public void refresh() {
        cancel();
        if (!repository.hasSession()) {
            state.setValue(new State(State.Status.SIGNED_OUT, Collections.emptyList(),
                    State.Footer.NONE, false, AppError.sessionExpired()));
            return;
        }
        State current = state.getValue();
        boolean showing = current != null && current.status == State.Status.CONTENT;
        if (!showing) {
            state.setValue(new State(State.Status.LOADING, Collections.emptyList(),
                    State.Footer.NONE, false, null));
        }
        inFlight = repository.list(1, result -> {
            inFlight = null;
            if (!result.isSuccess()) {
                fail(result.getError(), false);
                return;
            }
            loaded.clear();
            accept(result.getValue());
        });
    }

    /** Loads the next page when there is one and nothing is in flight. */
    public void loadMore() {
        State current = state.getValue();
        if (inFlight != null || current == null || current.status != State.Status.CONTENT
                || !current.hasMore) {
            return;
        }
        state.setValue(new State(State.Status.CONTENT, loaded, State.Footer.LOADING, true, null));
        inFlight = repository.list(loadedPage + 1, result -> {
            inFlight = null;
            if (!result.isSuccess()) {
                fail(result.getError(), true);
                return;
            }
            accept(result.getValue());
        });
    }

    private void accept(@NonNull ItineraryPageResponse page) {
        for (ItinerarySummary item : page.getItems()) {
            boolean duplicate = false;
            for (ItinerarySummary existing : loaded) {
                if (existing.getId() == item.getId()) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                loaded.add(item);
            }
        }
        loadedPage = page.getPage();
        totalPages = page.getTotalPages();
        boolean more = loadedPage < totalPages;
        state.setValue(loaded.isEmpty()
                ? new State(State.Status.EMPTY, loaded, State.Footer.NONE, false, null)
                : new State(State.Status.CONTENT, loaded, State.Footer.NONE, more, null));
    }

    private void fail(@NonNull AppError error, boolean more) {
        if (error.getKind() == AppError.Kind.SESSION_EXPIRED) {
            state.setValue(new State(State.Status.SIGNED_OUT, Collections.emptyList(),
                    State.Footer.NONE, false, error));
        } else if (more || !loaded.isEmpty()) {
            state.setValue(new State(State.Status.CONTENT, loaded,
                    more ? State.Footer.FAILED : State.Footer.NONE, loadedPage < totalPages,
                    more ? error : null));
        } else {
            state.setValue(new State(State.Status.ERROR, Collections.emptyList(),
                    State.Footer.NONE, false, error));
        }
    }

    @Override
    protected void onCleared() {
        cancel();
    }

    private void cancel() {
        if (inFlight != null) {
            inFlight.cancel();
            inFlight = null;
        }
    }
}
