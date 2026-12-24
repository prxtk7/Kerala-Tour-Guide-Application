package com.keralaexplorer.app.data.result;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

/**
 * A failed API call, classified by the envelope's {@code error.code} (TECHNICAL_DESIGN §C2.4,
 * §C2.5). The UI maps {@link Kind} to string resources; developer {@code message} text is never
 * shown.
 */
public final class AppError {

    public enum Kind {
        /** {@code 409 EMAIL_ALREADY_REGISTERED}. */
        EMAIL_ALREADY_REGISTERED,
        /** {@code 401 INVALID_CREDENTIALS}. */
        INVALID_CREDENTIALS,
        /** {@code 422 VALIDATION_ERROR}; see {@link #getFieldErrors()}. */
        VALIDATION_ERROR,
        /** {@code 429 RATE_LIMITED}; see {@link #getRetryAfterSeconds()}. */
        RATE_LIMITED,
        /** {@code 503 SERVICE_BUSY}. */
        SERVICE_BUSY,
        /** {@code 503 SERVICE_UNAVAILABLE}, or a {@code 503} without a recognised code. */
        SERVICE_UNAVAILABLE,
        /** No HTTP response: connection refused, timeout, connection reset. */
        UNREACHABLE,
        /** {@code 401 REFRESH_TOKEN_INVALID} during refresh, or no stored session: log in again. */
        SESSION_EXPIRED,
        /** {@code 404 DESTINATION_NOT_FOUND}: the requested item does not exist. */
        NOT_FOUND,
        /**
         * {@code 404 ITINERARY_NOT_FOUND}: deleted, or not the signed-in user's (TECHNICAL_DESIGN
         * §C9; ownership is never revealed).
         */
        ITINERARY_NOT_FOUND,
        /** {@code 409 VERSION_CONFLICT}: the itinerary changed since it was loaded (FR-067). */
        VERSION_CONFLICT,
        /** {@code 503 PLANNER_TIMEOUT}: generation was stopped; nothing was saved (AC-032). */
        PLANNER_TIMEOUT,
        /** Any other status, code or unreadable body. */
        UNEXPECTED
    }

    /** One {@code details} entry of a {@code VALIDATION_ERROR}. */
    public static final class FieldError {
        @Nullable
        private final String field;
        @NonNull
        private final String code;

        public FieldError(@Nullable String field, @NonNull String code) {
            this.field = field;
            this.code = code;
        }

        /** Request field name (e.g. {@code email}), or {@code null} for model-level checks. */
        @Nullable
        public String getField() {
            return field;
        }

        /** Upper-cased validation code, e.g. {@code STRING_TOO_SHORT}. */
        @NonNull
        public String getCode() {
            return code;
        }
    }

    @NonNull
    private final Kind kind;
    private final int httpCode;
    private final long retryAfterSeconds;
    @NonNull
    private final List<FieldError> fieldErrors;

    private AppError(@NonNull Kind kind, int httpCode, long retryAfterSeconds,
                     @NonNull List<FieldError> fieldErrors) {
        this.kind = kind;
        this.httpCode = httpCode;
        this.retryAfterSeconds = retryAfterSeconds;
        this.fieldErrors = Collections.unmodifiableList(fieldErrors);
    }

    @NonNull
    public static AppError of(@NonNull Kind kind, int httpCode) {
        return new AppError(kind, httpCode, 0, Collections.emptyList());
    }

    @NonNull
    public static AppError withRetryAfter(@NonNull Kind kind, int httpCode, long retryAfterSeconds) {
        return new AppError(kind, httpCode, Math.max(0, retryAfterSeconds), Collections.emptyList());
    }

    @NonNull
    public static AppError validation(int httpCode, @NonNull List<FieldError> fieldErrors) {
        return new AppError(Kind.VALIDATION_ERROR, httpCode, 0, fieldErrors);
    }

    @NonNull
    public static AppError unreachable() {
        return of(Kind.UNREACHABLE, 0);
    }

    @NonNull
    public static AppError sessionExpired() {
        return of(Kind.SESSION_EXPIRED, 401);
    }

    /** {@code httpCode} is {@code 0} when there was no HTTP response. */
    @NonNull
    public static AppError unexpected(int httpCode) {
        return of(Kind.UNEXPECTED, httpCode);
    }

    @NonNull
    public Kind getKind() {
        return kind;
    }

    /** HTTP status, or {@code 0} without a response. */
    public int getHttpCode() {
        return httpCode;
    }

    /** {@code Retry-After} in seconds, or {@code 0} when absent or unparseable. */
    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    @NonNull
    public List<FieldError> getFieldErrors() {
        return fieldErrors;
    }

    @NonNull
    @Override
    public String toString() {
        return "AppError{" + kind + ", http=" + httpCode + ", retryAfter=" + retryAfterSeconds
                + ", fields=" + fieldErrors.size() + '}';
    }
}
