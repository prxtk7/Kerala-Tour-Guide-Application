package com.keralaexplorer.app.ui.catalogue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Client checks for the {@code q} parameter (TECHNICAL_DESIGN §C7.2): raw length ≤ 100,
 * 2–100 characters and ≤ 5 space-separated terms. The server folds case and diacritics and stays
 * the authority; its {@code QUERY_TOO_SHORT} / {@code TOO_MANY_TERMS} are mapped the same way.
 */
public final class SearchText {

    public enum Problem {
        TOO_SHORT,
        TOO_LONG,
        TOO_MANY_TERMS
    }

    static final int MIN_LENGTH = 2;
    static final int MAX_LENGTH = 100;
    static final int MAX_TERMS = 5;

    private SearchText() {
    }

    /** Surrounding whitespace removed and inner runs collapsed to one space; may be empty. */
    @NonNull
    public static String normalise(@NonNull String raw) {
        StringBuilder out = new StringBuilder();
        boolean space = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                space = out.length() > 0;
            } else {
                if (space) {
                    out.append(' ');
                    space = false;
                }
                out.append(c);
            }
        }
        return out.toString();
    }

    /** {@code null} when {@code normalised} is empty (no search) or acceptable. */
    @Nullable
    public static Problem validate(@NonNull String normalised) {
        if (normalised.isEmpty()) {
            return null;
        }
        int length = normalised.codePointCount(0, normalised.length());
        if (length < MIN_LENGTH) {
            return Problem.TOO_SHORT;
        }
        if (length > MAX_LENGTH) {
            return Problem.TOO_LONG;
        }
        if (normalised.split(" ").length > MAX_TERMS) {
            return Problem.TOO_MANY_TERMS;
        }
        return null;
    }

    /** Maps a server validation code for {@code q}; {@code null} if not a search problem. */
    @Nullable
    public static Problem fromServerCode(@NonNull String code) {
        switch (code) {
            case "QUERY_TOO_SHORT":
                return Problem.TOO_SHORT;
            case "TOO_MANY_TERMS":
                return Problem.TOO_MANY_TERMS;
            case "STRING_TOO_LONG":
                return Problem.TOO_LONG;
            default:
                return null;
        }
    }
}
