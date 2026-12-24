package com.keralaexplorer.app.data.network;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.result.AppError;

import java.io.IOException;

/**
 * Thrown by {@link TokenAuthenticator} when the access token could not be renewed. OkHttp fails
 * the original call with it, and {@link ApiErrors#fromFailure} turns it back into its
 * {@link AppError}.
 */
public final class TokenRefreshException extends IOException {

    @NonNull
    private final transient AppError error;

    public TokenRefreshException(@NonNull AppError error, @Nullable Throwable cause) {
        super("token refresh failed: " + error.getKind(), cause);
        this.error = error;
    }

    @NonNull
    public AppError getError() {
        return error;
    }
}
