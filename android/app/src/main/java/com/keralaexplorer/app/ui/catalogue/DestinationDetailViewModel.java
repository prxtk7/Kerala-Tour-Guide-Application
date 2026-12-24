package com.keralaexplorer.app.ui.catalogue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.model.DestinationDetailResponse;
import com.keralaexplorer.app.data.repository.CatalogueRepository;
import com.keralaexplorer.app.data.result.AppError;

import okhttp3.ResponseBody;
import retrofit2.Call;

/** Loads one destination's details (FR-023), across configuration changes. */
public class DestinationDetailViewModel extends ViewModel {

    /** Immutable screen state. */
    public static final class State {
        public enum Status { LOADING, LOADED, ERROR }

        @NonNull
        public final Status status;
        @Nullable
        public final DestinationDetailResponse destination;
        @Nullable
        public final AppError error;

        State(@NonNull Status status, @Nullable DestinationDetailResponse destination,
              @Nullable AppError error) {
            this.status = status;
            this.destination = destination;
            this.error = error;
        }
    }

    private final CatalogueRepository repository;
    private final MutableLiveData<State> state =
            new MutableLiveData<>(new State(State.Status.LOADING, null, null));

    @Nullable
    private Call<ResponseBody> inFlight;
    private long destinationId;

    public DestinationDetailViewModel() {
        this(AppContainer.get().getCatalogueRepository());
    }

    DestinationDetailViewModel(@NonNull CatalogueRepository repository) {
        this.repository = repository;
    }

    @NonNull
    public LiveData<State> getState() {
        return state;
    }

    /** Loads {@code id} once; later calls with the same ID (rotation) do nothing. */
    public void startIfNeeded(long id) {
        if (destinationId != id) {
            destinationId = id;
            retry();
        }
    }

    public void retry() {
        if (inFlight != null) {
            inFlight.cancel();
        }
        state.setValue(new State(State.Status.LOADING, null, null));
        inFlight = repository.getDestination(destinationId, result -> state.postValue(
                result.isSuccess()
                        ? new State(State.Status.LOADED, result.getValue(), null)
                        : new State(State.Status.ERROR, null, result.getError())));
    }

    @Override
    protected void onCleared() {
        if (inFlight != null) {
            inFlight.cancel();
            inFlight = null;
        }
    }
}
