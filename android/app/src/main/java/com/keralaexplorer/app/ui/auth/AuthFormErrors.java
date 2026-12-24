package com.keralaexplorer.app.ui.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.result.AppError;

import java.util.List;

/** Per-field problems of the login or registration form. {@code null} means the field is fine. */
public final class AuthFormErrors {

    public static final AuthFormErrors NONE = new AuthFormErrors(null, null, null, false);

    @Nullable
    private final FieldProblem email;
    @Nullable
    private final FieldProblem password;
    @Nullable
    private final FieldProblem displayName;
    /** A server detail that names no known field. */
    private final boolean other;

    public AuthFormErrors(@Nullable FieldProblem email, @Nullable FieldProblem password,
                          @Nullable FieldProblem displayName, boolean other) {
        this.email = email;
        this.password = password;
        this.displayName = displayName;
        this.other = other;
    }

    @Nullable
    public FieldProblem getEmail() {
        return email;
    }

    @Nullable
    public FieldProblem getPassword() {
        return password;
    }

    @Nullable
    public FieldProblem getDisplayName() {
        return displayName;
    }

    public boolean hasOther() {
        return other;
    }

    public boolean isEmpty() {
        return email == null && password == null && displayName == null && !other;
    }

    /**
     * Maps {@code VALIDATION_ERROR} details (field + upper-cased Pydantic code, TECHNICAL_DESIGN
     * §C2.4) to field problems. The first problem per field wins.
     */
    @NonNull
    public static AuthFormErrors fromServer(@NonNull List<AppError.FieldError> details) {
        FieldProblem email = null;
        FieldProblem password = null;
        FieldProblem displayName = null;
        boolean other = false;
        for (AppError.FieldError detail : details) {
            String code = detail.getCode();
            String field = detail.getField();
            if ("PASSWORD_EQUALS_EMAIL".equals(code)) {
                // Model-level check: reported without a field.
                if (password == null) {
                    password = FieldProblem.PASSWORD_EQUALS_EMAIL;
                }
            } else if ("email".equals(field)) {
                if (email == null) {
                    email = emailProblem(code);
                }
            } else if ("password".equals(field)) {
                if (password == null) {
                    password = passwordProblem(code);
                }
            } else if ("display_name".equals(field)) {
                if (displayName == null) {
                    displayName = displayNameProblem(code);
                }
            } else {
                other = true;
            }
        }
        return new AuthFormErrors(email, password, displayName, other);
    }

    @NonNull
    private static FieldProblem emailProblem(@NonNull String code) {
        switch (code) {
            case "MISSING":
            case "STRING_TOO_SHORT":
                return FieldProblem.REQUIRED;
            case "STRING_TOO_LONG":
                return FieldProblem.EMAIL_TOO_LONG;
            default:
                return FieldProblem.EMAIL_INVALID;
        }
    }

    @NonNull
    private static FieldProblem passwordProblem(@NonNull String code) {
        switch (code) {
            case "MISSING":
                return FieldProblem.REQUIRED;
            case "STRING_TOO_SHORT":
                return FieldProblem.PASSWORD_TOO_SHORT;
            case "STRING_TOO_LONG":
                return FieldProblem.PASSWORD_TOO_LONG;
            default:
                return FieldProblem.INVALID;
        }
    }

    @NonNull
    private static FieldProblem displayNameProblem(@NonNull String code) {
        switch (code) {
            case "MISSING":
            case "STRING_TOO_SHORT":
                return FieldProblem.REQUIRED;
            case "STRING_TOO_LONG":
                return FieldProblem.DISPLAY_NAME_TOO_LONG;
            case "CONTROL_CHARACTERS":
                return FieldProblem.DISPLAY_NAME_INVALID_CHARACTERS;
            default:
                return FieldProblem.INVALID;
        }
    }
}
