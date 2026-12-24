package com.keralaexplorer.app.data.auth;

import androidx.annotation.NonNull;

import java.util.Objects;

/** The current session's access and refresh tokens. Never logged. */
public final class StoredTokens {

    @NonNull
    private final String accessToken;
    @NonNull
    private final String refreshToken;

    public StoredTokens(@NonNull String accessToken, @NonNull String refreshToken) {
        if (accessToken.isEmpty() || refreshToken.isEmpty()) {
            throw new IllegalArgumentException("tokens must not be empty");
        }
        this.accessToken = accessToken;
        this.refreshToken = refreshToken;
    }

    @NonNull
    public String getAccessToken() {
        return accessToken;
    }

    @NonNull
    public String getRefreshToken() {
        return refreshToken;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof StoredTokens)) {
            return false;
        }
        StoredTokens that = (StoredTokens) o;
        return accessToken.equals(that.accessToken) && refreshToken.equals(that.refreshToken);
    }

    @Override
    public int hashCode() {
        return Objects.hash(accessToken, refreshToken);
    }

    /** Deliberately omits the token values. */
    @NonNull
    @Override
    public String toString() {
        return "StoredTokens{…}";
    }
}
