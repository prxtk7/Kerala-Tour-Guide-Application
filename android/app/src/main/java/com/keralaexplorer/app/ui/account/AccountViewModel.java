package com.keralaexplorer.app.ui.account;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.repository.AuthRepository;

import okhttp3.ResponseBody;
import retrofit2.Call;

/** Loads the current user and handles logout, across configuration changes. */
public class AccountViewModel extends ViewModel {

    private final AuthRepository repository;
    private final MutableLiveData<AccountUiState> state =
            new MutableLiveData<>(AccountUiState.loading());

    @Nullable
    private Call<ResponseBody> inFlight;
    private boolean started;

    public AccountViewModel() {
        this(AppContainer.get().getAuthRepository());
    }

    AccountViewModel(@NonNull AuthRepository repository) {
        this.repository = repository;
    }

    @NonNull
    public LiveData<AccountUiState> getState() {
        return state;
    }

    public boolean hasSession() {
        return repository.hasSession();
    }

    /** Loads the user once; later calls (e.g. after rotation) do nothing. */
    public void startIfNeeded() {
        if (!started) {
            refresh();
        }
    }

    /** Reloads {@code GET /users/me}. Call on the main thread. */
    public void refresh() {
        started = true;
        cancelInFlight();
        state.setValue(AccountUiState.loading());
        inFlight = repository.getCurrentUser(result -> state.postValue(result.isSuccess()
                ? AccountUiState.loaded(result.getValue())
                : AccountUiState.failed(result.getError())));
    }

    /**
     * Logs out (FR-004): local tokens are cleared at once and the screen leaves immediately; the
     * server call continues in the background and may fail without effect on the device.
     */
    public void logout() {
        cancelInFlight();
        repository.logout(() -> { });
        state.setValue(AccountUiState.signedOut());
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
