package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;

import com.google.gson.annotations.SerializedName;

/** Body of {@code POST /auth/refresh} and {@code POST /auth/logout} (TECHNICAL_DESIGN §C4.3–C4.4). */
public final class RefreshTokenRequest {

    @SerializedName("refresh_token")
    private final String refreshToken;

    public RefreshTokenRequest(@NonNull String refreshToken) {
        this.refreshToken = refreshToken;
    }
}
