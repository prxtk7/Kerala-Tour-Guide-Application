package com.keralaexplorer.app.data.network;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.keralaexplorer.app.data.model.ErrorEnvelope;
import com.keralaexplorer.app.data.result.AppError;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.Headers;
import okhttp3.ResponseBody;

/** Maps HTTP failures and the error envelope's {@code error.code} to {@link AppError}. */
public final class ApiErrors {

    static final String CODE_EMAIL_ALREADY_REGISTERED = "EMAIL_ALREADY_REGISTERED";
    static final String CODE_INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    static final String CODE_VALIDATION_ERROR = "VALIDATION_ERROR";
    static final String CODE_RATE_LIMITED = "RATE_LIMITED";
    static final String CODE_SERVICE_BUSY = "SERVICE_BUSY";
    static final String CODE_SERVICE_UNAVAILABLE = "SERVICE_UNAVAILABLE";
    static final String CODE_REFRESH_TOKEN_INVALID = "REFRESH_TOKEN_INVALID";
    static final String CODE_DESTINATION_NOT_FOUND = "DESTINATION_NOT_FOUND";
    static final String CODE_ITINERARY_NOT_FOUND = "ITINERARY_NOT_FOUND";
    static final String CODE_VERSION_CONFLICT = "VERSION_CONFLICT";
    static final String CODE_PLANNER_TIMEOUT = "PLANNER_TIMEOUT";

    private static final int HTTP_UNAUTHORIZED = 401;
    private static final int HTTP_TOO_MANY_REQUESTS = 429;
    private static final int HTTP_SERVICE_UNAVAILABLE = 503;

    private static final Gson GSON = new Gson();

    private ApiErrors() {
    }

    /** Classifies a non-success response. Consumes and closes {@code body}. */
    @NonNull
    public static AppError fromResponse(int httpCode, @NonNull Headers headers,
                                        @Nullable ResponseBody body) {
        ErrorEnvelope.Body error = parseEnvelope(body);
        String code = error != null ? error.getCode() : null;
        long retryAfter = parseRetryAfterSeconds(headers.get("Retry-After"));
        if (code != null) {
            switch (code) {
                case CODE_EMAIL_ALREADY_REGISTERED:
                    return AppError.of(AppError.Kind.EMAIL_ALREADY_REGISTERED, httpCode);
                case CODE_INVALID_CREDENTIALS:
                    return AppError.of(AppError.Kind.INVALID_CREDENTIALS, httpCode);
                case CODE_VALIDATION_ERROR:
                    return AppError.validation(httpCode, fieldErrors(error));
                case CODE_RATE_LIMITED:
                    return AppError.withRetryAfter(AppError.Kind.RATE_LIMITED, httpCode, retryAfter);
                case CODE_SERVICE_BUSY:
                    return AppError.withRetryAfter(AppError.Kind.SERVICE_BUSY, httpCode, retryAfter);
                case CODE_SERVICE_UNAVAILABLE:
                    return AppError.withRetryAfter(
                            AppError.Kind.SERVICE_UNAVAILABLE, httpCode, retryAfter);
                case CODE_DESTINATION_NOT_FOUND:
                    return AppError.of(AppError.Kind.NOT_FOUND, httpCode);
                case CODE_ITINERARY_NOT_FOUND:
                    return AppError.of(AppError.Kind.ITINERARY_NOT_FOUND, httpCode);
                case CODE_VERSION_CONFLICT:
                    return AppError.of(AppError.Kind.VERSION_CONFLICT, httpCode);
                case CODE_PLANNER_TIMEOUT:
                    return AppError.of(AppError.Kind.PLANNER_TIMEOUT, httpCode);
                case CODE_REFRESH_TOKEN_INVALID:
                    if (httpCode == HTTP_UNAUTHORIZED) {
                        return AppError.sessionExpired();
                    }
                    break;
                default:
                    break;
            }
        }
        // No recognised code (proxy page, unparseable body): classify by status where it is
        // unambiguous, otherwise report an unexpected response.
        if (httpCode == HTTP_TOO_MANY_REQUESTS) {
            return AppError.withRetryAfter(AppError.Kind.RATE_LIMITED, httpCode, retryAfter);
        }
        if (httpCode == HTTP_SERVICE_UNAVAILABLE) {
            return AppError.withRetryAfter(AppError.Kind.SERVICE_UNAVAILABLE, httpCode, retryAfter);
        }
        return AppError.unexpected(httpCode);
    }

    /** Classifies a call that produced no usable response. */
    @NonNull
    public static AppError fromFailure(@NonNull Throwable t) {
        if (t instanceof TokenRefreshException) {
            return ((TokenRefreshException) t).getError();
        }
        if (t instanceof IOException) {
            return AppError.unreachable();
        }
        return AppError.unexpected(0);
    }

    /** {@code Retry-After} as delta-seconds; {@code 0} when absent, negative or not a number. */
    static long parseRetryAfterSeconds(@Nullable String value) {
        if (value == null) {
            return 0;
        }
        try {
            return Math.max(0, Long.parseLong(value.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Parses a JSON body into {@code type}; returns {@code null} if absent or malformed. Closes it. */
    @Nullable
    public static <T> T parseBody(@Nullable ResponseBody body, @NonNull Class<T> type) {
        return parseBody(body, (java.lang.reflect.Type) type);
    }

    /** As {@link #parseBody(ResponseBody, Class)}, for generic types such as lists. */
    @Nullable
    public static <T> T parseBody(@Nullable ResponseBody body, @NonNull java.lang.reflect.Type type) {
        if (body == null) {
            return null;
        }
        try (ResponseBody closeable = body) {
            return GSON.fromJson(closeable.string(), type);
        } catch (IOException | JsonParseException | IllegalStateException | ClassCastException e) {
            return null;
        }
    }

    @Nullable
    private static ErrorEnvelope.Body parseEnvelope(@Nullable ResponseBody body) {
        ErrorEnvelope envelope = parseBody(body, ErrorEnvelope.class);
        return envelope != null ? envelope.getError() : null;
    }

    @NonNull
    private static List<AppError.FieldError> fieldErrors(@NonNull ErrorEnvelope.Body error) {
        List<AppError.FieldError> result = new ArrayList<>();
        List<ErrorEnvelope.Detail> details = error.getDetails();
        if (details != null) {
            for (ErrorEnvelope.Detail detail : details) {
                if (detail != null && detail.getCode() != null) {
                    result.add(new AppError.FieldError(detail.getField(), detail.getCode()));
                }
            }
        }
        return result;
    }
}
