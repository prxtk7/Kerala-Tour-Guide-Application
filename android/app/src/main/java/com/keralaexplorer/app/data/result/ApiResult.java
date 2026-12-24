package com.keralaexplorer.app.data.result;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Either a value or an {@link AppError}. */
public final class ApiResult<T> {

    /** Receives exactly one result per call that was not cancelled. */
    public interface Callback<T> {
        void onResult(@NonNull ApiResult<T> result);
    }

    @Nullable
    private final T value;
    @Nullable
    private final AppError error;

    private ApiResult(@Nullable T value, @Nullable AppError error) {
        this.value = value;
        this.error = error;
    }

    @NonNull
    public static <T> ApiResult<T> success(@NonNull T value) {
        return new ApiResult<>(value, null);
    }

    @NonNull
    public static <T> ApiResult<T> failure(@NonNull AppError error) {
        return new ApiResult<>(null, error);
    }

    public boolean isSuccess() {
        return error == null;
    }

    /** The value; only valid when {@link #isSuccess()}. */
    @NonNull
    public T getValue() {
        if (value == null) {
            throw new IllegalStateException("failed result has no value: " + error);
        }
        return value;
    }

    /** The error; only valid when not {@link #isSuccess()}. */
    @NonNull
    public AppError getError() {
        if (error == null) {
            throw new IllegalStateException("successful result has no error");
        }
        return error;
    }
}
