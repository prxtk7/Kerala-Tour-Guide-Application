package com.keralaexplorer.app.data.repository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.auth.InMemoryTokenStore;
import com.keralaexplorer.app.data.model.Preferences;
import com.keralaexplorer.app.data.model.PreferencesRequest;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.result.ApiResult;
import com.keralaexplorer.app.data.result.AppError;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.OkHttpClient;

/** {@code GET}/{@code PUT /users/me/preferences} (TECHNICAL_DESIGN §C5.5, §C5.6). */
public class PreferencesRepositoryTest {

    private static final String PREFERENCES_JSON = "{\"preferred_category_codes\":"
            + "[\"SYNTHETIC_A\",\"SYNTHETIC_B\"],\"pace\":\"RELAXED\","
            + "\"default_day_start_time\":\"08:30\",\"default_day_end_time\":\"18:30\","
            + "\"questionnaire_completed\":true}";

    private MockWebServer server;
    private InMemoryTokenStore store;
    private PreferencesRepository repository;

    @Before
    public void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        store = new InMemoryTokenStore("access-1", "refresh-1");
        String baseUrl = server.url("/api/v1/").toString();
        OkHttpClient authClient = ApiClient.authEndpointClient(ApiClient.newClientBuilder().build());
        repository = new PreferencesRepository(
                ApiClient.createAuthenticated(baseUrl, authClient, store), store);
    }

    @After
    public void tearDown() {
        server.close();
    }

    @Test
    public void get_parses_andSendsTheBearerToken() throws Exception {
        enqueue(200, PREFERENCES_JSON);

        ApiResult<Preferences> result = await(cb -> repository.getPreferences(cb::accept));

        assertTrue(result.isSuccess());
        Preferences preferences = result.getValue();
        assertEquals(Arrays.asList("SYNTHETIC_A", "SYNTHETIC_B"),
                preferences.getPreferredCategoryCodes());
        assertEquals("RELAXED", preferences.getPace());
        assertEquals("08:30", preferences.getDefaultDayStartTime());
        assertTrue(preferences.isQuestionnaireCompleted());
        RecordedRequest request = server.takeRequest();
        assertEquals("GET", request.getMethod());
        assertEquals("/api/v1/users/me/preferences", request.getUrl().encodedPath());
        assertEquals("Bearer access-1", request.getHeaders().get("Authorization"));
    }

    @Test
    public void put_sendsTheFullReplacement() throws Exception {
        enqueue(200, PREFERENCES_JSON);

        ApiResult<Preferences> result = await(cb -> repository.savePreferences(
                new PreferencesRequest(Arrays.asList("SYNTHETIC_A", "SYNTHETIC_B"), "RELAXED",
                        "08:30", "18:30", true), cb::accept));

        assertTrue(result.isSuccess());
        RecordedRequest request = server.takeRequest();
        assertEquals("PUT", request.getMethod());
        assertEquals("{\"preferred_category_codes\":[\"SYNTHETIC_A\",\"SYNTHETIC_B\"],"
                + "\"pace\":\"RELAXED\",\"default_day_start_time\":\"08:30\","
                + "\"default_day_end_time\":\"18:30\",\"mark_questionnaire_completed\":true}",
                request.getBody().utf8());
    }

    @Test
    public void put_withoutCompletion_omitsTheFlag() throws Exception {
        enqueue(200, PREFERENCES_JSON);

        ApiResult<Preferences> result = await(cb -> repository.savePreferences(
                new PreferencesRequest(java.util.Collections.emptyList(), "MODERATE", "09:00",
                        "18:00", false), cb::accept));

        assertTrue(result.isSuccess());
        assertFalse(server.takeRequest().getBody().utf8().contains("mark_questionnaire_completed"));
    }

    @Test
    public void unknownCategory_isAValidationErrorWithItsCode() throws Exception {
        enqueue(422, "{\"error\":{\"code\":\"VALIDATION_ERROR\",\"message\":\"m\",\"details\":"
                + "[{\"field\":\"preferred_category_codes\",\"code\":\"UNKNOWN_CATEGORY\","
                + "\"message\":\"m\"}],\"request_id\":\"r\"}}");

        ApiResult<Preferences> result = await(cb -> repository.getPreferences(cb::accept));

        assertFalse(result.isSuccess());
        assertEquals(AppError.Kind.VALIDATION_ERROR, result.getError().getKind());
        assertEquals("UNKNOWN_CATEGORY", result.getError().getFieldErrors().get(0).getCode());
    }

    @Test
    public void malformedBody_isUnexpected() throws Exception {
        enqueue(200, "{\"preferred_category_codes\":[],\"pace\":\"FAST\","
                + "\"default_day_start_time\":\"09:00\",\"default_day_end_time\":\"18:00\"}");

        ApiResult<Preferences> result = await(cb -> repository.getPreferences(cb::accept));

        assertEquals(AppError.Kind.UNEXPECTED, result.getError().getKind());
    }

    @Test
    public void rejectedRefresh_isSessionExpired() throws Exception {
        enqueueError(401, "TOKEN_EXPIRED");
        enqueueError(401, "REFRESH_TOKEN_INVALID");

        ApiResult<Preferences> result = await(cb -> repository.getPreferences(cb::accept));

        assertEquals(AppError.Kind.SESSION_EXPIRED, result.getError().getKind());
        assertFalse(repository.hasSession());
    }

    @Test
    public void serverStopped_isUnreachable() throws Exception {
        server.close();

        ApiResult<Preferences> result = await(cb -> repository.getPreferences(cb::accept));

        assertEquals(AppError.Kind.UNREACHABLE, result.getError().getKind());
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
