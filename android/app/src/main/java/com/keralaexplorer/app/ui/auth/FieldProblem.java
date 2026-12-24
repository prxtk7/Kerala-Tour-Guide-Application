package com.keralaexplorer.app.ui.auth;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import com.keralaexplorer.app.R;

/** A problem with one form field, found on the device or reported by the server. */
public enum FieldProblem {
    REQUIRED(R.string.field_required),
    EMAIL_INVALID(R.string.field_email_invalid),
    EMAIL_TOO_LONG(R.string.field_email_too_long),
    PASSWORD_TOO_SHORT(R.string.field_password_too_short),
    PASSWORD_TOO_LONG(R.string.field_password_too_long),
    PASSWORD_EQUALS_EMAIL(R.string.field_password_equals_email),
    DISPLAY_NAME_TOO_LONG(R.string.field_display_name_too_long),
    DISPLAY_NAME_INVALID_CHARACTERS(R.string.field_display_name_invalid_characters),
    /** A server code without a specific message. */
    INVALID(R.string.field_invalid);

    @StringRes
    private final int messageRes;

    FieldProblem(@StringRes int messageRes) {
        this.messageRes = messageRes;
    }

    @StringRes
    public int getMessageRes() {
        return messageRes;
    }

    @NonNull
    @Override
    public String toString() {
        return name();
    }
}
