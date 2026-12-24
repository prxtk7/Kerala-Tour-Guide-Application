package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;

import com.google.gson.annotations.SerializedName;

/** Body of {@code POST /auth/login} (TECHNICAL_DESIGN §C4.2). */
public final class LoginRequest {

    @SerializedName("email")
    private final String email;

    @SerializedName("password")
    private final String password;

    public LoginRequest(@NonNull String email, @NonNull String password) {
        this.email = email;
        this.password = password;
    }
}
