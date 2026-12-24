package com.keralaexplorer.app.ui.health;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Immutable state of the backend health screen. */
public final class HealthUiState {

    public enum Status {
        /** Request in flight. */
        LOADING,
        /** {@code 200} with {@code status} and {@code database} both {@code "ok"}. */
        HEALTHY,
        /** {@code 503}: the service is up but its database is not. */
        DATABASE_UNAVAILABLE,
        /** No HTTP response: backend stopped, wrong address, timeout. */
        UNREACHABLE,
        /** Any other status code or a body that does not match the health contract. */
        UNEXPECTED_RESPONSE
    }

    @NonNull
    private final Status status;
    @Nullable
    private final String version;
    private final int httpCode;

    private HealthUiState(@NonNull Status status, @Nullable String version, int httpCode) {
        this.status = status;
        this.version = version;
        this.httpCode = httpCode;
    }

    @NonNull
    public static HealthUiState loading() {
        return new HealthUiState(Status.LOADING, null, 0);
    }

    @NonNull
    public static HealthUiState healthy(@Nullable String version) {
        return new HealthUiState(Status.HEALTHY, version, 200);
    }

    @NonNull
    public static HealthUiState databaseUnavailable(@Nullable String version) {
        return new HealthUiState(Status.DATABASE_UNAVAILABLE, version, 503);
    }

    @NonNull
    public static HealthUiState unreachable() {
        return new HealthUiState(Status.UNREACHABLE, null, 0);
    }

    /** {@code httpCode} is {@code 0} when no status code is available. */
    @NonNull
    public static HealthUiState unexpectedResponse(int httpCode) {
        return new HealthUiState(Status.UNEXPECTED_RESPONSE, null, httpCode);
    }

    @NonNull
    public Status getStatus() {
        return status;
    }

    /** Backend application version, when the response included one. */
    @Nullable
    public String getVersion() {
        return version;
    }

    /** HTTP status code, or {@code 0} when there was no response. */
    public int getHttpCode() {
        return httpCode;
    }
}
