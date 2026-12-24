package com.keralaexplorer.app.data.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/** {@code tokens} object of register, login and refresh responses (TECHNICAL_DESIGN §C4.1). */
public final class TokenResponse {

    @SerializedName("access_token")
    @Nullable
    private String accessToken;

    @SerializedName("token_type")
    @Nullable
    private String tokenType;

    @SerializedName("expires_in")
    private long expiresIn;

    @SerializedName("refresh_token")
    @Nullable
    private String refreshToken;

    @SerializedName("refresh_expires_in")
    private long refreshExpiresIn;

    @Nullable
    public String getAccessToken() {
        return accessToken;
    }

    @Nullable
    public String getTokenType() {
        return tokenType;
    }

    /** Access-token lifetime in seconds. */
    public long getExpiresIn() {
        return expiresIn;
    }

    @Nullable
    public String getRefreshToken() {
        return refreshToken;
    }

    /** Refresh-token lifetime in seconds. */
    public long getRefreshExpiresIn() {
        return refreshExpiresIn;
    }

    /** True when both tokens are present and the type is {@code bearer}. */
    public boolean isComplete() {
        return accessToken != null && !accessToken.isEmpty()
                && refreshToken != null && !refreshToken.isEmpty()
                && "bearer".equalsIgnoreCase(tokenType);
    }
}
