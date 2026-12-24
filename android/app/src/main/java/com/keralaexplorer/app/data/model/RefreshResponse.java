package com.keralaexplorer.app.data.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/** Body of a {@code 200} refresh response (TECHNICAL_DESIGN §C4.3). */
public final class RefreshResponse {

    @SerializedName("tokens")
    @Nullable
    private TokenResponse tokens;

    @Nullable
    public TokenResponse getTokens() {
        return tokens;
    }
}
