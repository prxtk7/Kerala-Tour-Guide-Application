package com.keralaexplorer.app.data.model;

import androidx.annotation.NonNull;

import com.google.gson.annotations.SerializedName;

/** Body of {@code POST /auth/register} (TECHNICAL_DESIGN §C4.1). */
public final class RegisterRequest {

    @SerializedName("email")
    private final String email;

    @SerializedName("password")
    private final String password;

    @SerializedName("display_name")
    private final String displayName;

    public RegisterRequest(@NonNull String email, @NonNull String password,
                           @NonNull String displayName) {
        this.email = email;
        this.password = password;
        this.displayName = displayName;
    }
}
