package com.keralaexplorer.app.data.repository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.auth.InMemoryTokenStore;
import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.model.UserResponse;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.result.ApiResult;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.data.selection.SelectionStorage;
import com.keralaexplorer.app.data.selection.SelectionStore;
import com.keralaexplorer.app.data.selection.SessionScopedTokenStore;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.OkHttpClient;

/** Register, login, current user and logout against MockWebServer (TECHNICAL_DESIGN §C4, §C5.1). */
public class AuthRepositoryTest {

    private static final String AUTH_JSON = "{\"user\":{\"id\":17,\"email\":\"traveller@example.com\","
            + "\"display_name\":\"Asha\",\"questionnaire_completed\":false,"
            + "\"created_at\":\"2027-01-02T10:00:00Z\"},\"tokens\":{\"access_token\":\"access-1\","
            + "\"token_type\":\"bearer\",\"expires_in\":1800,\"refresh_token\":\"refresh-1\","
            + "\"refresh_expires_in\":2592000,\"future_field\":true}}";

    private MockWebServer server;
    private InMemoryTokenStore store;
    private AuthRepository repository;

    @Before
    public void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        store = new InMemoryTokenStore();
        repository = newRepository(server.url("/api/v1/").toString());
    }

    @After
    public void tearDown() {
        server.close();
    }

    @Test
    public void register_storesSession_andSendsTheDocumentedBody() throws Exception {
        enqueue(201, AUTH_JSON);

        ApiResult<UserResponse> result = await(cb -> repository.register(
                "traveller@example.com", "a-long-passphrase", "Asha", cb::accept));

        assertTrue(result.isSuccess());
        assertEquals("Asha", result.getValue().getDisplayName());
        assertEquals(new StoredTokens("access-1", "refresh-1"), store.read());
        RecordedRequest request = server.takeRequest();
        assertEquals("POST", request.getMethod());
        assertEquals("/api/v1/auth/register", request.getUrl().encodedPath());
        assertNull(request.getHeaders().get("Authorization"));
        assertEquals("{\"email\":\"traveller@example.com\",\"password\":\"a-long-passphrase\","
                + "\"display_name\":\"Asha\"}", request.getBody().utf8());
    }

    @Test
    public void register_duplicateEmail_isEmailAlreadyRegistered_andStoresNothing() throws Exception {
        enqueueError(409, "EMAIL_ALREADY_REGISTERED");

        AppError error = registerError();

        assertEquals(AppError.Kind.EMAIL_ALREADY_REGISTERED, error.getKind());
        assertNull(store.read());
    }

    @Test
    public void register_validationError_carriesFieldDetails() throws Exception {
        enqueue(422, "{\"error\":{\"code\":\"VALIDATION_ERROR\",\"message\":\"m\",\"details\":["
                + "{\"field\":\"email\",\"code\":\"INVALID_EMAIL\",\"message\":\"m\"}],"
                + "\"request_id\":\"r\"}}");

        AppError error = registerError();

        assertEquals(AppError.Kind.VALIDATION_ERROR, error.getKind());
        assertEquals("email", error.getFieldErrors().get(0).getField());
        assertEquals("INVALID_EMAIL", error.getFieldErrors().get(0).getCode());
    }

    @Test
    public void login_success_storesSession() throws Exception {
        enqueue(200, AUTH_JSON);

        ApiResult<UserResponse> result = await(cb -> repository.login(
                "traveller@example.com", "a-long-passphrase", cb::accept));

        assertTrue(result.isSuccess());
        assertTrue(repository.hasSession());
        assertEquals("/api/v1/auth/login", server.takeRequest().getUrl().encodedPath());
    }

    @Test
    public void login_wrongPassword_isInvalidCredentials() throws Exception {
        enqueueError(401, "INVALID_CREDENTIALS");
        assertEquals(AppError.Kind.INVALID_CREDENTIALS, loginError().getKind());
        assertNull(store.read());
    }

    @Test
    public void login_rateLimited_reportsRetryAfter() throws Exception {
        server.enqueue(new MockResponse.Builder()
                .code(429)
                .addHeader("Content-Type", "application/json")
                .addHeader("Retry-After", "60")
                .body("{\"error\":{\"code\":\"RATE_LIMITED\",\"message\":\"m\",\"details\":[],"
                        + "\"request_id\":\"r\"}}")
                .build());

        AppError error = loginError();

        assertEquals(AppError.Kind.RATE_LIMITED, error.getKind());
        assertEquals(60, error.getRetryAfterSeconds());
    }

    @Test
    public void login_serviceBusy() throws Exception {
        enqueueError(503, "SERVICE_BUSY");
        assertEquals(AppError.Kind.SERVICE_BUSY, loginError().getKind());
    }

    @Test
    public void login_malformedSuccessBody_isUnexpected_andStoresNothing() throws Exception {
        enqueue(200, "{not json");

        AppError error = loginError();

        assertEquals(AppError.Kind.UNEXPECTED, error.getKind());
        assertEquals(200, error.getHttpCode());
        assertNull(store.read());
    }

    @Test
    public void login_serverStopped_isUnreachable() throws Exception {
        String baseUrl = server.url("/api/v1/").toString();
        server.close();
        repository = newRepository(baseUrl);

        assertEquals(AppError.Kind.UNREACHABLE, loginError().getKind());
    }

    @Test
    public void currentUser_sendsBearerToken() throws Exception {
        store.save(new StoredTokens("access-1", "refresh-1"));
        enqueue(200, "{\"id\":17,\"email\":\"traveller@example.com\",\"display_name\":\"Asha\","
                + "\"questionnaire_completed\":false,\"created_at\":\"2027-01-02T10:00:00Z\"}");

        ApiResult<UserResponse> result = await(cb -> repository.getCurrentUser(cb::accept));

        assertTrue(result.isSuccess());
        assertEquals("traveller@example.com", result.getValue().getEmail());
        RecordedRequest request = server.takeRequest();
        assertEquals("/api/v1/users/me", request.getUrl().encodedPath());
        assertEquals("Bearer access-1", request.getHeaders().get("Authorization"));
    }

    @Test
    public void currentUser_withoutSession_isSessionExpired() throws Exception {
        enqueueError(401, "TOKEN_MISSING");

        ApiResult<UserResponse> result = await(cb -> repository.getCurrentUser(cb::accept));

        assertFalse(result.isSuccess());
        assertEquals(AppError.Kind.SESSION_EXPIRED, result.getError().getKind());
    }

    @Test
    public void logout_clearsTokens_andRevokesTheRefreshTokenOnTheServer() throws Exception {
        store.save(new StoredTokens("access-1", "refresh-1"));
        server.enqueue(new MockResponse.Builder().code(204).build());

        awaitLogout();

        assertNull(store.read());
        RecordedRequest request = server.takeRequest();
        assertEquals("/api/v1/auth/logout", request.getUrl().encodedPath());
        assertEquals("{\"refresh_token\":\"refresh-1\"}", request.getBody().utf8());
        assertNull(request.getHeaders().get("Authorization"));
    }

    @Test
    public void logout_clearsTokens_evenWhenTheServerCallFails() throws Exception {
        store.save(new StoredTokens("access-1", "refresh-1"));
        enqueueError(500, "INTERNAL_ERROR");

        awaitLogout();

        assertNull(store.read());
    }

    @Test
    public void logout_clearsTokens_evenWhenTheServerIsUnreachable() throws Exception {
        String baseUrl = server.url("/api/v1/").toString();
        server.close();
        repository = newRepository(baseUrl);
        store.save(new StoredTokens("access-1", "refresh-1"));

        awaitLogout();

        assertNull(store.read());
    }

    @Test
    public void login_overAStoredSession_replacesIt_andEmptiesTheSelection() throws Exception {
        // Account switch on a shared device: user A's selection must not reach user B (FR-040).
        SelectionStore selection = new SelectionStore(new SelectionStorage.InMemory());
        SessionScopedTokenStore scoped = new SessionScopedTokenStore(
                new InMemoryTokenStore("access-a", "refresh-a"), selection);
        selection.add(5);
        selection.add(8);
        String baseUrl = server.url("/api/v1/").toString();
        OkHttpClient authClient = ApiClient.authEndpointClient(ApiClient.newClientBuilder().build());
        AuthRepository switching = new AuthRepository(ApiClient.create(baseUrl, authClient),
                ApiClient.createAuthenticated(baseUrl, authClient, scoped), scoped);
        enqueue(200, AUTH_JSON);

        ApiResult<UserResponse> result = await(cb -> switching.login(
                "traveller@example.com", "a-long-passphrase", cb::accept));

        assertTrue(result.isSuccess());
        assertEquals("access-1", scoped.read().getAccessToken());
        assertTrue(selection.getIds().isEmpty());
    }

    @Test
    public void logout_emptiesTheSelection_evenWhenTheServerCallFails() throws Exception {
        SelectionStore selection = new SelectionStore(new SelectionStorage.InMemory());
        SessionScopedTokenStore scoped = new SessionScopedTokenStore(
                new InMemoryTokenStore("access-1", "refresh-1"), selection);
        selection.add(3);
        String baseUrl = server.url("/api/v1/").toString();
        OkHttpClient authClient = ApiClient.authEndpointClient(ApiClient.newClientBuilder().build());
        repository = new AuthRepository(ApiClient.create(baseUrl, authClient),
                ApiClient.createAuthenticated(baseUrl, authClient, scoped), scoped);
        enqueueError(500, "INTERNAL_ERROR");

        awaitLogout();

        assertNull(scoped.read());
        assertTrue(selection.getIds().isEmpty());
    }

    private AuthRepository newRepository(String baseUrl) {
        OkHttpClient authClient = ApiClient.authEndpointClient(ApiClient.newClientBuilder().build());
        return new AuthRepository(ApiClient.create(baseUrl, authClient),
                ApiClient.createAuthenticated(baseUrl, authClient, store), store);
    }

    private AppError registerError() throws InterruptedException {
        ApiResult<UserResponse> result = await(cb -> repository.register(
                "traveller@example.com", "a-long-passphrase", "Asha", cb::accept));
        assertFalse(result.isSuccess());
        return result.getError();
    }

    private AppError loginError() throws InterruptedException {
        ApiResult<UserResponse> result = await(cb -> repository.login(
                "traveller@example.com", "wrong-password!", cb::accept));
        assertFalse(result.isSuccess());
        return result.getError();
    }

    private void awaitLogout() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        repository.logout(done::countDown);
        assertTrue("logout timed out", done.await(20, TimeUnit.SECONDS));
    }

    private void enqueue(int code, String body) {
        server.enqueue(new MockResponse.Builder()
                .code(code)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build());
    }

    private void enqueueError(int code, String errorCode) {
        enqueue(code, "{\"error\":{\"code\":\"" + errorCode + "\",\"message\":\"m\","
                + "\"details\":[],\"request_id\":\"r\"}}");
    }

    private static <T> ApiResult<T> await(Consumer<Consumer<ApiResult<T>>> start)
            throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ApiResult<T>> result = new AtomicReference<>();
        start.accept(value -> {
            result.set(value);
            done.countDown();
        });
        assertTrue("request timed out", done.await(20, TimeUnit.SECONDS));
        return result.get();
    }
}
