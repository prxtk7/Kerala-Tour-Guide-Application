package com.keralaexplorer.app.ui.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.repository.AuthRepository;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;

import okhttp3.ResponseBody;
import retrofit2.Call;

/** Login form state and the local-network permission prompt, kept across rotation. */
public class LoginViewModel extends ViewModel {

    private final AuthRepository repository;
    private final MutableLiveData<AuthFormState> state =
            new MutableLiveData<>(AuthFormState.editing());
    private final MutableLiveData<LocalNetworkPermission.Action> permissionPrompt =
            new MutableLiveData<>(LocalNetworkPermission.Action.NONE);

    @Nullable
    private Call<ResponseBody> inFlight;
    /** The user denied the re-request from the rationale: only the Settings hint remains. */
    private boolean reRequestDenied;

    public LoginViewModel() {
        this(AppContainer.get().getAuthRepository());
    }

    LoginViewModel(@NonNull AuthRepository repository) {
        this.repository = repository;
    }

    @NonNull
    public LiveData<AuthFormState> getState() {
        return state;
    }

    @NonNull
    public LiveData<LocalNetworkPermission.Action> getPermissionPrompt() {
        return permissionPrompt;
    }

    public boolean hasSession() {
        return repository.hasSession();
    }

    /** Validates on the device, then calls {@code POST /auth/login}. Call on the main thread. */
    public void submit(@NonNull String email, @NonNull String password) {
        AuthFormState current = state.getValue();
        if (current != null && current.getStatus() != AuthFormState.Status.EDITING) {
            return;
        }
        AuthFormErrors problems = AuthInputValidator.validateLogin(email, password);
        if (!problems.isEmpty()) {
            state.setValue(AuthFormState.invalid(problems));
            return;
        }
        state.setValue(AuthFormState.submitting());
        inFlight = repository.login(AuthInputValidator.normaliseEmail(email), password,
                result -> state.postValue(result.isSuccess()
                        ? AuthFormState.signedIn()
                        : AuthFormState.failed(result.getError())));
    }

    /** Shows that the previous session ended and the user must log in again. */
    public void showSessionExpired() {
        state.setValue(AuthFormState.failed(AppError.sessionExpired()));
    }

    public void showPermissionPrompt(@NonNull LocalNetworkPermission.Action action) {
        permissionPrompt.setValue(action);
    }

    public boolean isReRequestDenied() {
        return reRequestDenied;
    }

    public void setReRequestDenied() {
        reRequestDenied = true;
    }

    @Override
    protected void onCleared() {
        if (inFlight != null) {
            inFlight.cancel();
            inFlight = null;
        }
    }
}
