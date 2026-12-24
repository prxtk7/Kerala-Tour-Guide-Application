package com.keralaexplorer.app.ui.health;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.repository.HealthRepository;
import com.keralaexplorer.app.data.repository.HealthResult;

import okhttp3.ResponseBody;
import retrofit2.Call;

/** Holds the backend health state across configuration changes. */
public class HealthViewModel extends ViewModel {

    private final HealthRepository repository;
    private final MutableLiveData<HealthUiState> state =
            new MutableLiveData<>(HealthUiState.loading());

    @Nullable
    private Call<ResponseBody> inFlight;
    private boolean started;

    public HealthViewModel() {
        this(new HealthRepository(ApiClient.getRetrofit()));
    }

    HealthViewModel(@NonNull HealthRepository repository) {
        this.repository = repository;
    }

    @NonNull
    public LiveData<HealthUiState> getState() {
        return state;
    }

    /** Runs the first check once; later calls (e.g. after rotation) do nothing. */
    public void startIfNeeded() {
        if (!started) {
            refresh();
        }
    }

    /** Cancels any check in progress and starts a new one. Call on the main thread. */
    public void refresh() {
        started = true;
        cancelInFlight();
        state.setValue(HealthUiState.loading());
        inFlight = repository.checkHealth(result -> state.postValue(toUiState(result)));
    }

    /** Maps the data-layer result to screen state (the data layer has no UI dependency). */
    @NonNull
    static HealthUiState toUiState(@NonNull HealthResult result) {
        switch (result.getStatus()) {
            case HEALTHY:
                return HealthUiState.healthy(result.getVersion());
            case DATABASE_UNAVAILABLE:
                return HealthUiState.databaseUnavailable(result.getVersion());
            case UNREACHABLE:
                return HealthUiState.unreachable();
            case UNEXPECTED_RESPONSE:
            default:
                return HealthUiState.unexpectedResponse(result.getHttpCode());
        }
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
