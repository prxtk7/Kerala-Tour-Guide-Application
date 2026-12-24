package com.keralaexplorer.app.data.repository;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Outcome of one {@code GET /health} call, independent of any screen. */
public final class HealthResult {

    public enum Status {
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

    private HealthResult(@NonNull Status status, @Nullable String version, int httpCode) {
        this.status = status;
        this.version = version;
        this.httpCode = httpCode;
    }

    @NonNull
    static HealthResult healthy(@Nullable String version) {
        return new HealthResult(Status.HEALTHY, version, 200);
    }

    @NonNull
    static HealthResult databaseUnavailable(@Nullable String version) {
        return new HealthResult(Status.DATABASE_UNAVAILABLE, version, 503);
    }

    @NonNull
    static HealthResult unreachable() {
        return new HealthResult(Status.UNREACHABLE, null, 0);
    }

    /** {@code httpCode} is {@code 0} when no status code is available. */
    @NonNull
    static HealthResult unexpectedResponse(int httpCode) {
        return new HealthResult(Status.UNEXPECTED_RESPONSE, null, httpCode);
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
