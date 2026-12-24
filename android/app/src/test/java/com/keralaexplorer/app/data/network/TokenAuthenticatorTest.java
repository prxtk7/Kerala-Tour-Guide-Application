package com.keralaexplorer.app.data.network;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.keralaexplorer.app.data.auth.InMemoryTokenStore;
import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.model.RefreshTokenRequest;
import com.keralaexplorer.app.data.result.AppError;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.SocketEffect;
import okhttp3.OkHttpClient;
import okhttp3.ResponseBody;
import retrofit2.Response;

/**
 * Refresh outcomes of {@link TokenAuthenticator} (TECHNICAL_DESIGN §A4; DEVELOPMENT_PLAN Q-21)
 * against a fake backend.
 */
public class TokenAuthenticatorTest {

    private MockWebServer server;
    private FakeAuthBackend backend;
    private InMemoryTokenStore store;
    private final AtomicLong monotonicMillis = new AtomicLong(1_000_000);
    private UserApi userApi;
    private AuthApi authApiOnAuthenticatedClient;

    @Before
    public void setUp() throws IOException {
        backend = new FakeAuthBackend();
        server = new MockWebServer();
        server.setDispatcher(backend);
        server.start();
        store = new InMemoryTokenStore("expired-access", "refresh-1");

        String baseUrl = server.url("/api/v1/").toString();
        OkHttpClient authClient = ApiClient.authEndpointClient(ApiClient.newClientBuilder().build());
        AuthApi refreshApi = ApiClient.create(baseUrl, authClient).create(AuthApi.class);
        TokenAuthenticator authenticator = new TokenAuthenticator(
                store, refreshApi, monotonicMillis::get, System::currentTimeMillis);
        OkHttpClient client = authClient.newBuilder()
                .addInterceptor(new AuthInterceptor(store))
                .authenticator(authenticator)
                .build();
        userApi = ApiClient.create(baseUrl, client).create(UserApi.class);
        authApiOnAuthenticatedClient = ApiClient.create(baseUrl, client).create(AuthApi.class);
    }

    @After
    public void tearDown() {
        server.close();
    }

    @Test
    public void expiredAccess_refreshesOnce_storesRotatedTokens_andRetriesWithNewToken()
            throws Exception {
        Response<ResponseBody> response = userApi.getCurrentUser().execute();

        assertEquals(200, response.code());
        response.body().close();
        assertEquals(1, backend.refreshCount.get());
        assertTrue(backend.refreshBodies.get(0).contains("\"refresh_token\":\"refresh-1\""));
        assertEquals(new StoredTokens("fresh-access", "refresh-2"), store.read());
        assertEquals(List.of("Bearer expired-access", "Bearer fresh-access"),
                backend.userAuthorizations);
    }

    @Test
    public void refreshTokenInvalid_clearsTokens_andReportsSessionExpired() throws Exception {
        backend.refreshResponse = () -> FakeAuthBackend.error(401, "REFRESH_TOKEN_INVALID");

        AppError error = executeExpectingRefreshFailure();

        assertEquals(AppError.Kind.SESSION_EXPIRED, error.getKind());
        assertNull(store.read());
        assertEquals(1, backend.refreshCount.get());
    }

    @Test
    public void networkFailureDuringRefresh_keepsTokens_andReportsUnreachable() throws Exception {
        // The server receives the refresh but the response is lost; there is no silent retry,
        // which would present the already-rotated token again.
        backend.refreshResponse = () -> new MockResponse.Builder()
                .onResponseStart(new SocketEffect.CloseSocket())
                .build();

        AppError error = executeExpectingRefreshFailure();

        assertEquals(AppError.Kind.UNREACHABLE, error.getKind());
        assertEquals(new StoredTokens("expired-access", "refresh-1"), store.read());
        assertEquals(0, store.getClearCount());
        assertEquals(1, backend.refreshCount.get());
    }

    @Test
    public void rateLimited_keepsTokens_reportsRetryAfter_andBlocksRefreshUntilItElapses()
            throws Exception {
        backend.refreshResponse = () -> new MockResponse.Builder()
                .code(429)
                .addHeader("Content-Type", "application/json")
                .addHeader("Retry-After", "30")
                .body("{\"error\":{\"code\":\"RATE_LIMITED\",\"message\":\"m\",\"details\":[],"
                        + "\"request_id\":\"r\"}}")
                .build();

        AppError first = executeExpectingRefreshFailure();
        assertEquals(AppError.Kind.RATE_LIMITED, first.getKind());
        assertEquals(30, first.getRetryAfterSeconds());
        assertEquals(1, backend.refreshCount.get());

        // Within Retry-After: no new refresh request is sent.
        monotonicMillis.addAndGet(10_000);
        AppError second = executeExpectingRefreshFailure();
        assertEquals(AppError.Kind.RATE_LIMITED, second.getKind());
        assertEquals(20, second.getRetryAfterSeconds());
        assertEquals(1, backend.refreshCount.get());
        assertEquals(new StoredTokens("expired-access", "refresh-1"), store.read());

        // After Retry-After: the next request may refresh again.
        monotonicMillis.addAndGet(20_000);
        backend.refreshResponse = () -> FakeAuthBackend.tokens("fresh-access", "refresh-2");
        Response<ResponseBody> third = userApi.getCurrentUser().execute();
        assertEquals(200, third.code());
        third.body().close();
        assertEquals(2, backend.refreshCount.get());
    }

    @Test
    public void rateLimitedWithoutRetryAfter_blocksForOneSecond() throws Exception {
        backend.refreshResponse = () -> FakeAuthBackend.error(429, "RATE_LIMITED");

        AppError error = executeExpectingRefreshFailure();

        assertEquals(AppError.Kind.RATE_LIMITED, error.getKind());
        assertEquals(TokenAuthenticator.MIN_RATE_LIMIT_BLOCK_SECONDS, error.getRetryAfterSeconds());
        executeExpectingRefreshFailure();
        assertEquals(1, backend.refreshCount.get());
    }

    @Test
    public void serviceBusy_keepsTokens() throws Exception {
        assertRecoverable(FakeAuthBackend.error(503, "SERVICE_BUSY"), AppError.Kind.SERVICE_BUSY, 503);
    }

    @Test
    public void serviceUnavailable_keepsTokens() throws Exception {
        assertRecoverable(FakeAuthBackend.error(503, "SERVICE_UNAVAILABLE"),
                AppError.Kind.SERVICE_UNAVAILABLE, 503);
    }

    @Test
    public void unrecognised503_isServiceUnavailable_keepsTokens() throws Exception {
        assertRecoverable(FakeAuthBackend.json(503, "<html>maintenance</html>"),
                AppError.Kind.SERVICE_UNAVAILABLE, 503);
    }

    @Test
    public void internalServerError_isUnexpected_keepsTokens() throws Exception {
        assertRecoverable(FakeAuthBackend.error(500, "INTERNAL_ERROR"), AppError.Kind.UNEXPECTED, 500);
    }

    @Test
    public void badGateway_isUnexpected_keepsTokens() throws Exception {
        assertRecoverable(FakeAuthBackend.json(502, "bad gateway"), AppError.Kind.UNEXPECTED, 502);
    }

    @Test
    public void unparseableSuccess_isUnexpected_keepsTokens() throws Exception {
        assertRecoverable(FakeAuthBackend.json(200, "{not json"), AppError.Kind.UNEXPECTED, 200);
    }

    @Test
    public void successWithoutTokens_isUnexpected_keepsTokens() throws Exception {
        assertRecoverable(FakeAuthBackend.json(200, "{\"tokens\":{\"token_type\":\"bearer\"}}"),
                AppError.Kind.UNEXPECTED, 200);
    }

    @Test
    public void other401Code_isUnexpected_keepsTokens() throws Exception {
        assertRecoverable(FakeAuthBackend.error(401, "TOKEN_INVALID"), AppError.Kind.UNEXPECTED, 401);
    }

    @Test
    public void validationError_isUnexpected_keepsTokens() throws Exception {
        assertRecoverable(FakeAuthBackend.error(422, "VALIDATION_ERROR"), AppError.Kind.UNEXPECTED, 422);
    }

    @Test
    public void retriedRequestStillUnauthorized_isReturnedWithoutASecondRefresh() throws Exception {
        backend.validAccessToken = "never-accepted";

        Response<ResponseBody> response = userApi.getCurrentUser().execute();

        assertEquals(401, response.code());
        response.errorBody().close();
        assertEquals(1, backend.refreshCount.get());
        assertEquals(2, backend.userCount.get());
        // The rotated tokens are kept: only REFRESH_TOKEN_INVALID ends the session.
        assertEquals(new StoredTokens("fresh-access", "refresh-2"), store.read());
    }

    @Test
    public void requestWithoutSession_isNotRefreshed() throws Exception {
        store.clear();

        Response<ResponseBody> response = userApi.getCurrentUser().execute();

        assertEquals(401, response.code());
        response.errorBody().close();
        assertEquals(0, backend.refreshCount.get());
        assertEquals(List.of("null"), backend.userAuthorizations);
    }

    @Test
    public void authEndpoints_neverCarryTheBearerToken() throws Exception {
        server.setDispatcher(new mockwebserver3.Dispatcher() {
            @Override
            public MockResponse dispatch(mockwebserver3.RecordedRequest request) {
                assertNull(request.getHeaders().get("Authorization"));
                return new MockResponse.Builder().code(204).build();
            }
        });

        Response<ResponseBody> response = authApiOnAuthenticatedClient
                .logout(new RefreshTokenRequest("refresh-1")).execute();

        assertEquals(204, response.code());
        assertNull(server.takeRequest().getHeaders().get("Authorization"));
    }

    @Test
    public void fiveConcurrentExpiredRequests_causeOneRefresh_andAllSucceed() throws Exception {
        backend.expiredBarrier = new CyclicBarrier(5);
        backend.refreshResponse = () -> new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .headersDelay(300, TimeUnit.MILLISECONDS)
                .body("{\"tokens\":{\"access_token\":\"fresh-access\",\"token_type\":\"bearer\","
                        + "\"expires_in\":1800,\"refresh_token\":\"refresh-2\","
                        + "\"refresh_expires_in\":2592000}}")
                .build();

        List<Object> results = runConcurrently(5);

        assertEquals(0, backend.barrierTimeouts.get());
        assertEquals(1, backend.refreshCount.get());
        for (Object result : results) {
            assertEquals(200, result);
        }
        assertEquals(new StoredTokens("fresh-access", "refresh-2"), store.read());
    }

    @Test
    public void fiveConcurrentRequests_shareOneFailedRefresh() throws Exception {
        backend.expiredBarrier = new CyclicBarrier(5);
        backend.refreshResponse = () -> new MockResponse.Builder()
                .code(503)
                .addHeader("Content-Type", "application/json")
                .addHeader("Retry-After", "5")
                .headersDelay(300, TimeUnit.MILLISECONDS)
                .body("{\"error\":{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"m\","
                        + "\"details\":[],\"request_id\":\"r\"}}")
                .build();

        List<Object> results = runConcurrently(5);

        assertEquals(0, backend.barrierTimeouts.get());
        assertEquals(1, backend.refreshCount.get());
        for (Object result : results) {
            assertEquals(AppError.Kind.SERVICE_UNAVAILABLE, result);
        }
        assertEquals(new StoredTokens("expired-access", "refresh-1"), store.read());
    }

    private void assertRecoverable(MockResponse refresh, AppError.Kind kind, int httpCode)
            throws Exception {
        backend.refreshResponse = () -> refresh;

        AppError error = executeExpectingRefreshFailure();

        assertEquals(kind, error.getKind());
        assertEquals(httpCode, error.getHttpCode());
        assertEquals(new StoredTokens("expired-access", "refresh-1"), store.read());
        assertEquals(0, store.getClearCount());
        assertEquals(1, backend.refreshCount.get());
    }

    private AppError executeExpectingRefreshFailure() throws Exception {
        try {
            Response<ResponseBody> response = userApi.getCurrentUser().execute();
            fail("expected a refresh failure, got HTTP " + response.code());
            return null;
        } catch (TokenRefreshException e) {
            assertNotNull(e.getError());
            return ApiErrors.fromFailure(e);
        }
    }

    /** Returns per request the HTTP code, or the error kind of a failed refresh. */
    private List<Object> runConcurrently(int count) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            futures.add(executor.submit(() -> {
                start.await();
                try {
                    Response<ResponseBody> response = userApi.getCurrentUser().execute();
                    if (response.body() != null) {
                        response.body().close();
                    }
                    return (Object) response.code();
                } catch (TokenRefreshException e) {
                    return e.getError().getKind();
                }
            }));
        }
        start.countDown();
        List<Object> results = new ArrayList<>();
        for (Future<Object> future : futures) {
            results.add(future.get(30, TimeUnit.SECONDS));
        }
        executor.shutdownNow();
        return results;
    }
}
