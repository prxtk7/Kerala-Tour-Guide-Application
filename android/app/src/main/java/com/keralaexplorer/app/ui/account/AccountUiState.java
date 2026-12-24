package com.keralaexplorer.app.ui.account;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.model.UserResponse;
import com.keralaexplorer.app.data.result.AppError;

/** Immutable state of the signed-in screen. */
public final class AccountUiState {

    public enum Status {
        /** {@code GET /users/me} in flight. */
        LOADING,
        /** User loaded. */
        LOADED,
        /** Recoverable error; retry available. */
        FAILED,
        /** Logged out, or the session ended: the screen returns to login. */
        SIGNED_OUT
    }

    @NonNull
    private final Status status;
    @Nullable
    private final UserResponse user;
    @Nullable
    private final AppError error;
    private final boolean sessionExpired;

    private AccountUiState(@NonNull Status status, @Nullable UserResponse user,
                           @Nullable AppError error, boolean sessionExpired) {
        this.status = status;
        this.user = user;
        this.error = error;
        this.sessionExpired = sessionExpired;
    }

    @NonNull
    public static AccountUiState loading() {
        return new AccountUiState(Status.LOADING, null, null, false);
    }

    @NonNull
    public static AccountUiState loaded(@NonNull UserResponse user) {
        return new AccountUiState(Status.LOADED, user, null, false);
    }

    @NonNull
    public static AccountUiState failed(@NonNull AppError error) {
        if (error.getKind() == AppError.Kind.SESSION_EXPIRED) {
            return new AccountUiState(Status.SIGNED_OUT, null, error, true);
        }
        return new AccountUiState(Status.FAILED, null, error, false);
    }

    @NonNull
    public static AccountUiState signedOut() {
        return new AccountUiState(Status.SIGNED_OUT, null, null, false);
    }

    @NonNull
    public Status getStatus() {
        return status;
    }

    @Nullable
    public UserResponse getUser() {
        return user;
    }

    @Nullable
    public AppError getError() {
        return error;
    }

    /** True when the user did not log out but the session ended (refresh token invalid). */
    public boolean isSessionExpired() {
        return sessionExpired;
    }
}
