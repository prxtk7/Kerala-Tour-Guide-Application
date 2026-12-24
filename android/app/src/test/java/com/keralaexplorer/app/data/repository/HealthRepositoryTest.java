package com.keralaexplorer.app.data.repository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.network.ApiClient;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;

public class HealthRepositoryTest {

    private MockWebServer server;

    @Before
    public void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
    }

    @After
    public void tearDown() {
        server.close();
    }

    @Test
    public void okResponse_isHealthy_andCallsHealthPath() throws Exception {
        enqueue(200, "{\"status\":\"ok\",\"database\":\"ok\",\"version\":\"0.1.0\"}");

        HealthResult state = check(server.url("/api/v1/").toString());

        assertEquals(HealthResult.Status.HEALTHY, state.getStatus());
        assertEquals("0.1.0", state.getVersion());
        RecordedRequest request = server.takeRequest();
        assertEquals("GET", request.getMethod());
        assertEquals("/api/v1/health", request.getUrl().encodedPath());
    }

    @Test
    public void okResponse_withUnknownFields_isStillHealthy() throws Exception {
        enqueue(200, "{\"status\":\"ok\",\"database\":\"ok\",\"version\":\"0.2.0\",\"routing\":\"ok\"}");

        HealthResult state = check(server.url("/api/v1/").toString());

        assertEquals(HealthResult.Status.HEALTHY, state.getStatus());
        assertEquals("0.2.0", state.getVersion());
    }

    @Test
    public void serviceUnavailable_isDatabaseUnavailable() throws Exception {
        enqueue(503, "{\"status\":\"unavailable\",\"database\":\"unavailable\",\"version\":\"0.1.0\"}");

        HealthResult state = check(server.url("/api/v1/").toString());

        assertEquals(HealthResult.Status.DATABASE_UNAVAILABLE, state.getStatus());
        assertEquals("0.1.0", state.getVersion());
    }

    @Test
    public void otherStatusCode_isUnexpected() throws Exception {
        enqueue(500, "<html>Internal Server Error</html>");

        HealthResult state = check(server.url("/api/v1/").toString());

        assertEquals(HealthResult.Status.UNEXPECTED_RESPONSE, state.getStatus());
        assertEquals(500, state.getHttpCode());
        assertNull(state.getVersion());
    }

    @Test
    public void okWithMalformedBody_isUnexpected() throws Exception {
        enqueue(200, "{not json");

        HealthResult state = check(server.url("/api/v1/").toString());

        assertEquals(HealthResult.Status.UNEXPECTED_RESPONSE, state.getStatus());
        assertEquals(200, state.getHttpCode());
    }

    @Test
    public void okWithUnavailableStatus_isUnexpected() throws Exception {
        enqueue(200, "{\"status\":\"unavailable\",\"database\":\"unavailable\",\"version\":\"0.1.0\"}");

        HealthResult state = check(server.url("/api/v1/").toString());

        assertEquals(HealthResult.Status.UNEXPECTED_RESPONSE, state.getStatus());
    }

    @Test
    public void stoppedServer_isUnreachable() throws Exception {
        String baseUrl = server.url("/api/v1/").toString();
        server.close();

        HealthResult state = check(baseUrl);

        assertEquals(HealthResult.Status.UNREACHABLE, state.getStatus());
        assertEquals(0, state.getHttpCode());
    }

    private void enqueue(int code, String body) {
        server.enqueue(new MockResponse.Builder()
                .code(code)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build());
    }

    private static HealthResult check(String baseUrl) throws InterruptedException {
        HealthRepository repository = new HealthRepository(ApiClient.create(baseUrl));
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<HealthResult> result = new AtomicReference<>();
        repository.checkHealth(state -> {
            result.set(state);
            done.countDown();
        });
        assertTrue("health check timed out", done.await(20, TimeUnit.SECONDS));
        assertNotNull(result.get());
        return result.get();
    }
}
