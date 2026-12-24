package com.keralaexplorer.app.data.network;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.result.AppError;

import org.junit.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;

import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.ResponseBody;

/** {@code error.code} → {@link AppError} mapping (TECHNICAL_DESIGN §C2.4, §C2.5). */
public class ApiErrorsTest {

    private static final MediaType JSON = MediaType.get("application/json");

    @Test
    public void emailAlreadyRegistered() {
        assertKind(AppError.Kind.EMAIL_ALREADY_REGISTERED, map(409, "EMAIL_ALREADY_REGISTERED"));
    }

    @Test
    public void invalidCredentials() {
        assertKind(AppError.Kind.INVALID_CREDENTIALS, map(401, "INVALID_CREDENTIALS"));
    }

    @Test
    public void validationError_keepsFieldDetails() {
        AppError error = ApiErrors.fromResponse(422, Headers.of(), body(
                "{\"error\":{\"code\":\"VALIDATION_ERROR\",\"message\":\"m\",\"details\":["
                        + "{\"field\":\"password\",\"code\":\"STRING_TOO_SHORT\",\"message\":\"m\"},"
                        + "{\"field\":null,\"code\":\"PASSWORD_EQUALS_EMAIL\",\"message\":\"m\"}],"
                        + "\"request_id\":\"r\"}}"));

        assertEquals(AppError.Kind.VALIDATION_ERROR, error.getKind());
        assertEquals(2, error.getFieldErrors().size());
        assertEquals("password", error.getFieldErrors().get(0).getField());
        assertEquals("STRING_TOO_SHORT", error.getFieldErrors().get(0).getCode());
        assertEquals(null, error.getFieldErrors().get(1).getField());
        assertEquals("PASSWORD_EQUALS_EMAIL", error.getFieldErrors().get(1).getCode());
    }

    @Test
    public void rateLimited_readsRetryAfter() {
        AppError error = ApiErrors.fromResponse(429, Headers.of("Retry-After", "42"),
                envelope("RATE_LIMITED"));

        assertEquals(AppError.Kind.RATE_LIMITED, error.getKind());
        assertEquals(42, error.getRetryAfterSeconds());
    }

    @Test
    public void serviceBusy_andServiceUnavailable_readRetryAfter() {
        AppError busy = ApiErrors.fromResponse(503, Headers.of("Retry-After", "1"),
                envelope("SERVICE_BUSY"));
        AppError unavailable = ApiErrors.fromResponse(503, Headers.of("Retry-After", "5"),
                envelope("SERVICE_UNAVAILABLE"));

        assertEquals(AppError.Kind.SERVICE_BUSY, busy.getKind());
        assertEquals(1, busy.getRetryAfterSeconds());
        assertEquals(AppError.Kind.SERVICE_UNAVAILABLE, unavailable.getKind());
        assertEquals(5, unavailable.getRetryAfterSeconds());
    }

    @Test
    public void refreshTokenInvalid_isSessionExpired_onlyWith401() {
        assertKind(AppError.Kind.SESSION_EXPIRED, map(401, "REFRESH_TOKEN_INVALID"));
        assertKind(AppError.Kind.UNEXPECTED, map(400, "REFRESH_TOKEN_INVALID"));
    }

    @Test
    public void withoutEnvelope_429And503AreClassifiedByStatus() {
        assertKind(AppError.Kind.RATE_LIMITED,
                ApiErrors.fromResponse(429, Headers.of(), body("<html>slow down</html>")));
        assertKind(AppError.Kind.SERVICE_UNAVAILABLE,
                ApiErrors.fromResponse(503, Headers.of(), body("")));
    }

    @Test
    public void destinationNotFound() {
        assertKind(AppError.Kind.NOT_FOUND, map(404, "DESTINATION_NOT_FOUND"));
    }

    @Test
    public void unknownCodeOrStatus_isUnexpected_withHttpCode() {
        AppError error = map(500, "INTERNAL_ERROR");
        assertKind(AppError.Kind.UNEXPECTED, error);
        assertEquals(500, error.getHttpCode());
        assertKind(AppError.Kind.UNEXPECTED, ApiErrors.fromResponse(404, Headers.of(), null));
    }

    @Test
    public void retryAfter_ignoresMissingNegativeAndNonNumericValues() {
        assertEquals(0, ApiErrors.parseRetryAfterSeconds(null));
        assertEquals(0, ApiErrors.parseRetryAfterSeconds("-3"));
        assertEquals(0, ApiErrors.parseRetryAfterSeconds("Wed, 21 Oct 2026 07:28:00 GMT"));
        assertEquals(7, ApiErrors.parseRetryAfterSeconds(" 7 "));
    }

    @Test
    public void failures_mapToUnreachableOrTheRefreshError() {
        assertKind(AppError.Kind.UNREACHABLE, ApiErrors.fromFailure(new SocketTimeoutException()));
        assertKind(AppError.Kind.UNREACHABLE, ApiErrors.fromFailure(new IOException("reset")));
        assertKind(AppError.Kind.UNEXPECTED, ApiErrors.fromFailure(new IllegalStateException()));
        AppError refresh = AppError.withRetryAfter(AppError.Kind.RATE_LIMITED, 429, 9);
        assertTrue(ApiErrors.fromFailure(new TokenRefreshException(refresh, null)) == refresh);
    }

    private static AppError map(int status, String code) {
        return ApiErrors.fromResponse(status, Headers.of(), envelope(code));
    }

    private static ResponseBody envelope(String code) {
        return body("{\"error\":{\"code\":\"" + code + "\",\"message\":\"m\",\"details\":[],"
                + "\"request_id\":\"r\"}}");
    }

    private static ResponseBody body(String json) {
        return ResponseBody.create(json, JSON);
    }

    private static void assertKind(AppError.Kind expected, AppError actual) {
        assertEquals(actual.toString(), expected, actual.getKind());
    }
}
