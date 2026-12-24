package com.keralaexplorer.app.ui.common;

import android.content.res.Resources;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.result.AppError;

/** Maps {@link AppError} to user-facing text (TECHNICAL_DESIGN §A4.1: by {@code error.code}). */
public final class ErrorMessages {

    private static final long SECONDS_PER_MINUTE = 60;
    /** Up to this many seconds the wait is shown in seconds, beyond it in whole minutes. */
    private static final long SHOW_SECONDS_UP_TO = 120;

    private ErrorMessages() {
    }

    /** Message for {@code kind} without a duration. */
    @StringRes
    public static int messageRes(@NonNull AppError.Kind kind) {
        switch (kind) {
            case EMAIL_ALREADY_REGISTERED:
                return R.string.error_email_already_registered;
            case INVALID_CREDENTIALS:
                return R.string.error_invalid_credentials;
            case VALIDATION_ERROR:
                return R.string.error_validation;
            case RATE_LIMITED:
                return R.string.error_rate_limited;
            case SERVICE_BUSY:
                return R.string.error_service_busy;
            case SERVICE_UNAVAILABLE:
                return R.string.error_service_unavailable;
            case UNREACHABLE:
                return R.string.error_unreachable;
            case SESSION_EXPIRED:
                return R.string.error_session_expired;
            case NOT_FOUND:
                return R.string.error_not_found;
            case ITINERARY_NOT_FOUND:
                return R.string.error_itinerary_not_found;
            case VERSION_CONFLICT:
                return R.string.error_version_conflict;
            case PLANNER_TIMEOUT:
                return R.string.error_planner_timeout;
            case UNEXPECTED:
            default:
                return R.string.error_unexpected;
        }
    }

    @NonNull
    public static String describe(@NonNull Resources resources, @NonNull AppError error) {
        if (error.getKind() == AppError.Kind.RATE_LIMITED && error.getRetryAfterSeconds() > 0) {
            long seconds = error.getRetryAfterSeconds();
            if (seconds <= SHOW_SECONDS_UP_TO) {
                int value = (int) seconds;
                return resources.getQuantityString(R.plurals.error_rate_limited_seconds, value, value);
            }
            int minutes = (int) Math.min(Integer.MAX_VALUE,
                    (seconds + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE);
            return resources.getQuantityString(R.plurals.error_rate_limited_minutes, minutes, minutes);
        }
        if (error.getKind() == AppError.Kind.UNEXPECTED && error.getHttpCode() > 0) {
            return resources.getString(R.string.error_unexpected_code, error.getHttpCode());
        }
        return resources.getString(messageRes(error.getKind()));
    }
}
