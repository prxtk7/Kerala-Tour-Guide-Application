package com.keralaexplorer.app.ui.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Client-side checks mirroring TECHNICAL_DESIGN §C4.1 and the backend schemas. The server stays
 * the authority (it canonicalises emails and rejects special-use domains); these checks only
 * catch obvious mistakes before a request is sent. Lengths count Unicode code points, as the
 * backend does.
 */
public final class AuthInputValidator {

    static final int EMAIL_MAX_LENGTH = 254;
    static final int PASSWORD_MIN_LENGTH = 10;
    static final int PASSWORD_MAX_LENGTH = 128;
    static final int DISPLAY_NAME_MAX_LENGTH = 60;

    private AuthInputValidator() {
    }

    /** Login: both fields required; the password may not exceed the backend maximum. */
    @NonNull
    public static AuthFormErrors validateLogin(@NonNull String email, @NonNull String password) {
        FieldProblem emailProblem = strip(email).isEmpty() ? FieldProblem.REQUIRED : null;
        FieldProblem passwordProblem = null;
        if (password.isEmpty()) {
            passwordProblem = FieldProblem.REQUIRED;
        } else if (length(password) > PASSWORD_MAX_LENGTH) {
            passwordProblem = FieldProblem.PASSWORD_TOO_LONG;
        }
        return new AuthFormErrors(emailProblem, passwordProblem, null, false);
    }

    /** Registration: TECHNICAL_DESIGN §C4.1 field rules. */
    @NonNull
    public static AuthFormErrors validateRegistration(@NonNull String email,
                                                      @NonNull String password,
                                                      @NonNull String displayName) {
        return new AuthFormErrors(emailProblem(email), passwordProblem(password, email),
                displayNameProblem(displayName), false);
    }

    /** The email as sent: surrounding whitespace removed (the server trims and canonicalises). */
    @NonNull
    public static String normaliseEmail(@NonNull String email) {
        return strip(email);
    }

    /** The display name as sent: surrounding whitespace removed. */
    @NonNull
    public static String normaliseDisplayName(@NonNull String displayName) {
        return strip(displayName);
    }

    @Nullable
    private static FieldProblem emailProblem(@NonNull String raw) {
        String email = strip(raw);
        if (email.isEmpty()) {
            return FieldProblem.REQUIRED;
        }
        if (length(email) > EMAIL_MAX_LENGTH) {
            return FieldProblem.EMAIL_TOO_LONG;
        }
        int at = email.lastIndexOf('@');
        if (at <= 0 || at == email.length() - 1 || containsWhitespace(email)) {
            return FieldProblem.EMAIL_INVALID;
        }
        String domain = email.substring(at + 1);
        int dot = domain.indexOf('.');
        if (dot <= 0 || domain.endsWith(".") || domain.contains("..")) {
            return FieldProblem.EMAIL_INVALID;
        }
        return null;
    }

    @Nullable
    private static FieldProblem passwordProblem(@NonNull String password, @NonNull String email) {
        if (password.isEmpty()) {
            return FieldProblem.REQUIRED;
        }
        int length = length(password);
        if (length < PASSWORD_MIN_LENGTH) {
            return FieldProblem.PASSWORD_TOO_SHORT;
        }
        if (length > PASSWORD_MAX_LENGTH) {
            return FieldProblem.PASSWORD_TOO_LONG;
        }
        String normalisedEmail = strip(email).toLowerCase(Locale.ROOT);
        if (!normalisedEmail.isEmpty()
                && strip(password).toLowerCase(Locale.ROOT).equals(normalisedEmail)) {
            return FieldProblem.PASSWORD_EQUALS_EMAIL;
        }
        return null;
    }

    @Nullable
    private static FieldProblem displayNameProblem(@NonNull String raw) {
        String name = strip(raw);
        if (name.isEmpty()) {
            return FieldProblem.REQUIRED;
        }
        if (length(name) > DISPLAY_NAME_MAX_LENGTH) {
            return FieldProblem.DISPLAY_NAME_TOO_LONG;
        }
        for (int i = 0; i < name.length(); ) {
            int codePoint = name.codePointAt(i);
            if (Character.getType(codePoint) == Character.CONTROL) {
                return FieldProblem.DISPLAY_NAME_INVALID_CHARACTERS;
            }
            i += Character.charCount(codePoint);
        }
        return null;
    }

    private static int length(@NonNull String value) {
        return value.codePointCount(0, value.length());
    }

    private static boolean containsWhitespace(@NonNull String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** Unicode-aware trim ({@code String.strip()} needs API 33 on Android). */
    @NonNull
    static String strip(@NonNull String value) {
        int start = 0;
        int end = value.length();
        while (start < end && Character.isWhitespace(value.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }
}
