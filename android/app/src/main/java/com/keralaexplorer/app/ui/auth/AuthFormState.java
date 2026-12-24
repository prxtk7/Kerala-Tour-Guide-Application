package com.keralaexplorer.app.ui.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.result.AppError;

/** Immutable state of the login or registration form. */
public final class AuthFormState {

    public enum Status {
        /** Waiting for input; may show field problems or the last error. */
        EDITING,
        /** Request in flight; inputs and buttons disabled. */
        SUBMITTING,
        /** Session stored; the screen navigates to the signed-in screen. */
        SIGNED_IN
    }

    @NonNull
    private final Status status;
    @NonNull
    private final AuthFormErrors fieldErrors;
    @Nullable
    private final AppError error;

    private AuthFormState(@NonNull Status status, @NonNull AuthFormErrors fieldErrors,
                          @Nullable AppError error) {
        this.status = status;
        this.fieldErrors = fieldErrors;
        this.error = error;
    }

    @NonNull
    public static AuthFormState editing() {
        return new AuthFormState(Status.EDITING, AuthFormErrors.NONE, null);
    }

    @NonNull
    public static AuthFormState invalid(@NonNull AuthFormErrors fieldErrors) {
        return new AuthFormState(Status.EDITING, fieldErrors, null);
    }

    @NonNull
    public static AuthFormState submitting() {
        return new AuthFormState(Status.SUBMITTING, AuthFormErrors.NONE, null);
    }

    @NonNull
    public static AuthFormState failed(@NonNull AppError error) {
        AuthFormErrors fields = error.getKind() == AppError.Kind.VALIDATION_ERROR
                ? AuthFormErrors.fromServer(error.getFieldErrors())
                : AuthFormErrors.NONE;
        return new AuthFormState(Status.EDITING, fields, error);
    }

    @NonNull
    public static AuthFormState signedIn() {
        return new AuthFormState(Status.SIGNED_IN, AuthFormErrors.NONE, null);
    }

    @NonNull
    public Status getStatus() {
        return status;
    }

    @NonNull
    public AuthFormErrors getFieldErrors() {
        return fieldErrors;
    }

    /** The last request's error, shown as the form-level message. */
    @Nullable
    public AppError getError() {
        return error;
    }
}
