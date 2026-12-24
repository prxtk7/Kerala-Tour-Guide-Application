package com.keralaexplorer.app.data.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/**
 * Body of {@code GET /api/v1/health} for both {@code 200} and {@code 503}
 * (backend {@code HealthResponse}, TECHNICAL_DESIGN §C3). Unknown fields are ignored.
 */
public final class HealthResponse {

    public static final String STATUS_OK = "ok";
    public static final String STATUS_UNAVAILABLE = "unavailable";

    @SerializedName("status")
    @Nullable
    private String status;

    @SerializedName("database")
    @Nullable
    private String database;

    @SerializedName("version")
    @Nullable
    private String version;

    @Nullable
    public String getStatus() {
        return status;
    }

    @Nullable
    public String getDatabase() {
        return database;
    }

    @Nullable
    public String getVersion() {
        return version;
    }
}
