package com.keralaexplorer.app.data.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/** Body of {@code 201} register and {@code 200} login responses (TECHNICAL_DESIGN §C4.1–C4.2). */
public final class AuthResponse {

    @SerializedName("user")
    @Nullable
    private UserResponse user;

    @SerializedName("tokens")
    @Nullable
    private TokenResponse tokens;

    @Nullable
    public UserResponse getUser() {
        return user;
    }

    @Nullable
    public TokenResponse getTokens() {
        return tokens;
    }
}
