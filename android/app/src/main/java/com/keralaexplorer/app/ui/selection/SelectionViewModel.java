package com.keralaexplorer.app.ui.selection;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.model.DestinationMarker;
import com.keralaexplorer.app.data.repository.CatalogueRepository;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.data.selection.SelectionStore;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import okhttp3.ResponseBody;
import retrofit2.Call;

/**
 * The trip selection screen (FR-040). IDs come from the device; names come from one
 * {@code GET /destinations/markers} call (all active destinations, TECHNICAL_DESIGN §C7.3), so a
 * full selection costs one request, not twenty.
 */
public class SelectionViewModel extends ViewModel {

    /** Immutable screen state. */
    public static final class State {
        public enum Status { LOADING, EMPTY, CONTENT, ERROR }

        @NonNull
        public final Status status;
        @NonNull
        public final List<SelectionRow> rows;
        @Nullable
        public final AppError error;

        State(@NonNull Status status, @NonNull List<SelectionRow> rows, @Nullable AppError error) {
            this.status = status;
            this.rows = rows;
            this.error = error;
        }
    }

    private final SelectionStore store;
    private final CatalogueRepository repository;
    private final MutableLiveData<State> state = new MutableLiveData<>(
            new State(State.Status.LOADING, Collections.emptyList(), null));

    @Nullable
    private Call<ResponseBody> inFlight;
    @Nullable
    private Map<Long, String> activeNames;

    public SelectionViewModel() {
        this(AppContainer.get().getSelectionStore(), AppContainer.get().getCatalogueRepository());
    }

    SelectionViewModel(@NonNull SelectionStore store, @NonNull CatalogueRepository repository) {
        this.store = store;
        this.repository = repository;
    }

    @NonNull
    public LiveData<State> getState() {
        return state;
    }

    /**
     * Shows the current selection: from the names already loaded when every ID is known,
     * otherwise after loading the names. Call on resume, since other screens change the selection.
     */
    public void refresh() {
        List<Long> ids = store.getIds();
        if (ids.isEmpty()) {
            cancelInFlight();
            state.setValue(new State(State.Status.EMPTY, Collections.emptyList(), null));
            return;
        }
        if (activeNames != null) {
            state.setValue(new State(State.Status.CONTENT,
                    SelectionRow.build(ids, activeNames), null));
            return;
        }
        load();
    }

    /** Loads the names again (retry). */
    public void load() {
        cancelInFlight();
        if (store.getIds().isEmpty()) {
            state.setValue(new State(State.Status.EMPTY, Collections.emptyList(), null));
            return;
        }
        state.setValue(new State(State.Status.LOADING, Collections.emptyList(), null));
        inFlight = repository.getMarkers(result -> {
            inFlight = null;
            if (!result.isSuccess()) {
                state.setValue(new State(State.Status.ERROR, Collections.emptyList(),
                        result.getError()));
                return;
            }
            Map<Long, String> names = new HashMap<>();
            for (DestinationMarker marker : result.getValue()) {
                names.put(marker.getId(), marker.getName());
            }
            activeNames = names;
            refresh();
        });
    }

    public void remove(long id) {
        store.remove(id);
        refresh();
    }

    @Override
    protected void onCleared() {
        cancelInFlight();
    }

    private void cancelInFlight() {
        if (inFlight != null) {
            inFlight.cancel();
            inFlight = null;
        }
    }
}
