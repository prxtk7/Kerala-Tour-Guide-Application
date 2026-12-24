package com.keralaexplorer.app.ui.common;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.result.AppError;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

/** Every error kind has its own string resource (TECHNICAL_DESIGN §A4.1). */
public class ErrorMessagesTest {

    @Test
    public void everyKindHasADistinctMessage() {
        Set<Integer> seen = new HashSet<>();
        for (AppError.Kind kind : AppError.Kind.values()) {
            int res = ErrorMessages.messageRes(kind);
            assertNotEquals(kind.name(), 0, res);
            seen.add(res);
        }
        assertEquals(AppError.Kind.values().length, seen.size());
    }

    @Test
    public void codesMapToTheDocumentedMessages() {
        assertEquals(R.string.error_email_already_registered,
                ErrorMessages.messageRes(AppError.Kind.EMAIL_ALREADY_REGISTERED));
        assertEquals(R.string.error_invalid_credentials,
                ErrorMessages.messageRes(AppError.Kind.INVALID_CREDENTIALS));
        assertEquals(R.string.error_rate_limited, ErrorMessages.messageRes(AppError.Kind.RATE_LIMITED));
        assertEquals(R.string.error_service_busy, ErrorMessages.messageRes(AppError.Kind.SERVICE_BUSY));
        assertEquals(R.string.error_service_unavailable,
                ErrorMessages.messageRes(AppError.Kind.SERVICE_UNAVAILABLE));
        assertEquals(R.string.error_unreachable, ErrorMessages.messageRes(AppError.Kind.UNREACHABLE));
    }
}
