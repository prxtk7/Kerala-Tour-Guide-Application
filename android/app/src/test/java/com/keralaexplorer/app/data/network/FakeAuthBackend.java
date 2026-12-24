package com.keralaexplorer.app.data.network;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.RecordedRequest;

/**
 * Minimal stand-in for the backend's {@code GET /users/me} and {@code POST /auth/refresh}
 * (TECHNICAL_DESIGN §C4.3, §C5.1). {@code /users/me} succeeds only with {@link #validAccessToken}.
 */
public final class FakeAuthBackend extends Dispatcher {

    public static final String USER_JSON = "{\"id\":17,\"email\":\"traveller@example.com\","
            + "\"display_name\":\"Asha\",\"questionnaire_completed\":false,"
            + "\"created_at\":\"2027-01-02T10:00:00Z\"}";

    public volatile String validAccessToken = "fresh-access";
    @NonNull
    public volatile Supplier<MockResponse> refreshResponse = () -> tokens("fresh-access", "refresh-2");

    public final AtomicInteger refreshCount = new AtomicInteger();
    public final AtomicInteger userCount = new AtomicInteger();
    public final List<String> refreshBodies = new CopyOnWriteArrayList<>();
    public final List<String> userAuthorizations = new CopyOnWriteArrayList<>();

    /** When set, expired-token {@code /users/me} requests wait here so their 401s overlap. */
    @Nullable
    public volatile CyclicBarrier expiredBarrier;
    public final AtomicInteger barrierTimeouts = new AtomicInteger();

    @NonNull
    @Override
    public MockResponse dispatch(@NonNull RecordedRequest request) throws InterruptedException {
        String path = request.getUrl().encodedPath();
        if (path.endsWith("/auth/refresh")) {
            refreshCount.incrementAndGet();
            refreshBodies.add(request.getBody() == null ? "" : request.getBody().utf8());
            return refreshResponse.get();
        }
        if (path.endsWith("/users/me")) {
            userCount.incrementAndGet();
            String authorization = request.getHeaders().get("Authorization");
            userAuthorizations.add(String.valueOf(authorization));
            if (authorization == null) {
                return error(401, "TOKEN_MISSING");
            }
            if (authorization.equals("Bearer " + validAccessToken)) {
                return json(200, USER_JSON);
            }
            CyclicBarrier barrier = expiredBarrier;
            if (barrier != null) {
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                } catch (BrokenBarrierException | TimeoutException e) {
                    barrierTimeouts.incrementAndGet();
                }
            }
            return error(401, "TOKEN_EXPIRED");
        }
        return error(404, "NOT_FOUND");
    }

    @NonNull
    public static MockResponse tokens(@NonNull String access, @NonNull String refresh) {
        return json(200, "{\"tokens\":{\"access_token\":\"" + access + "\",\"token_type\":\"bearer\","
                + "\"expires_in\":1800,\"refresh_token\":\"" + refresh + "\","
                + "\"refresh_expires_in\":2592000}}");
    }

    @NonNull
    public static MockResponse error(int code, @NonNull String errorCode) {
        return json(code, "{\"error\":{\"code\":\"" + errorCode + "\",\"message\":\"test\","
                + "\"details\":[],\"request_id\":\"test-request\"}}");
    }

    @NonNull
    public static MockResponse json(int code, @NonNull String body) {
        return new MockResponse.Builder()
                .code(code)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }
}
