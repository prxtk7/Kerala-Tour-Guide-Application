package com.keralaexplorer.app.ui.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.repository.AuthRepository;

import okhttp3.ResponseBody;
import retrofit2.Call;

/** Registration form state, kept across rotation. */
public class RegisterViewModel extends ViewModel {

    private final AuthRepository repository;
    private final MutableLiveData<AuthFormState> state =
            new MutableLiveData<>(AuthFormState.editing());

    @Nullable
    private Call<ResponseBody> inFlight;

    public RegisterViewModel() {
        this(AppContainer.get().getAuthRepository());
    }

    RegisterViewModel(@NonNull AuthRepository repository) {
        this.repository = repository;
    }

    @NonNull
    public LiveData<AuthFormState> getState() {
        return state;
    }

    /** Validates on the device (§C4.1), then calls {@code POST /auth/register}. Main thread. */
    public void submit(@NonNull String email, @NonNull String password,
                       @NonNull String displayName) {
        AuthFormState current = state.getValue();
        if (current != null && current.getStatus() != AuthFormState.Status.EDITING) {
            return;
        }
        AuthFormErrors problems =
                AuthInputValidator.validateRegistration(email, password, displayName);
        if (!problems.isEmpty()) {
            state.setValue(AuthFormState.invalid(problems));
            return;
        }
        state.setValue(AuthFormState.submitting());
        inFlight = repository.register(AuthInputValidator.normaliseEmail(email), password,
                AuthInputValidator.normaliseDisplayName(displayName),
                result -> state.postValue(result.isSuccess()
                        ? AuthFormState.signedIn()
                        : AuthFormState.failed(result.getError())));
    }

    @Override
    protected void onCleared() {
        if (inFlight != null) {
            inFlight.cancel();
            inFlight = null;
        }
    }
}
