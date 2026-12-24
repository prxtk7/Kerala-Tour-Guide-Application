package com.keralaexplorer.app.data.repository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.auth.InMemoryTokenStore;
import com.keralaexplorer.app.data.model.GenerateItineraryRequest;
import com.keralaexplorer.app.data.model.ItineraryJson;
import com.keralaexplorer.app.data.model.ItineraryPageResponse;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.data.model.ScheduleUpdateRequest;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.result.ApiResult;
import com.keralaexplorer.app.data.result.AppError;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.OkHttpClient;

/** The itinerary endpoints of M6 (TECHNICAL_DESIGN §C5.11) as the app calls them. */
public class ItineraryRepositoryTest {

    private MockWebServer server;
    private InMemoryTokenStore store;
    private ItineraryRepository repository;

    @Before
    public void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        store = new InMemoryTokenStore("access-1", "refresh-1");
        String baseUrl = server.url("/api/v1/").toString();
        OkHttpClient authClient = ApiClient.authEndpointClient(ApiClient.newClientBuilder().build());
        repository = new ItineraryRepository(
                ApiClient.createAuthenticated(baseUrl, authClient, store), store);
    }

    @After
    public void tearDown() {
        server.close();
    }

    @Test
    public void generate_postsTheRequest_andParsesTheSavedItinerary() throws Exception {
        enqueue(201, ItineraryJson.ITINERARY);
        GenerateItineraryRequest request = new GenerateItineraryRequest("Synthetic trip",
                "2027-01-10", "2027-01-11", "09:00", "18:00",
                Collections.singletonList(new GenerateItineraryRequest.DayOverride(
                        "2027-01-11", "10:00", "17:00")),
                new GenerateItineraryRequest.StartLocation("Synthetic base", 10.0, 76.3),
                "BASE_CAMP", "MODERATE",
                Arrays.asList(new GenerateItineraryRequest.Destination(1, true),
                        new GenerateItineraryRequest.Destination(2, false)));

        ApiResult<ItineraryResponse> result = await(cb -> repository.generate(request, cb::accept));

        assertTrue(result.isSuccess());
        ItineraryResponse itinerary = result.getValue();
        assertEquals(41, itinerary.getId());
        assertEquals(3, itinerary.getVersion());
        assertEquals(2, itinerary.getDays().size());
        assertEquals(1, itinerary.getUnscheduled().size());
        assertTrue(itinerary.hasEstimatedLegs());
        RecordedRequest recorded = server.takeRequest();
        assertEquals("POST", recorded.getMethod());
        assertEquals("/api/v1/itineraries/generate", recorded.getUrl().encodedPath());
        assertEquals("Bearer access-1", recorded.getHeaders().get("Authorization"));
        String body = recorded.getBody().utf8();
        assertTrue(body, body.contains("\"title\":\"Synthetic trip\""));
        assertTrue(body, body.contains("\"start_date\":\"2027-01-10\""));
        assertTrue(body, body.contains("\"default_day_start_time\":\"09:00\""));
        assertTrue(body, body.contains("\"day_overrides\":[{\"date\":\"2027-01-11\","
                + "\"day_start_time\":\"10:00\",\"day_end_time\":\"17:00\"}]"));
        assertTrue(body, body.contains("\"start_location\":{\"label\":\"Synthetic base\","
                + "\"latitude\":10.0,\"longitude\":76.3}"));
        assertTrue(body, body.contains("\"trip_style\":\"BASE_CAMP\""));
        assertTrue(body, body.contains("\"pace\":\"MODERATE\""));
        assertTrue(body, body.contains("{\"destination_id\":1,\"priority\":\"HIGH\"}"));
        assertTrue(body, body.contains("{\"destination_id\":2,\"priority\":\"NORMAL\"}"));
    }

    @Test
    public void list_requestsAPage_andParsesTheSummaries() throws Exception {
        enqueue(200, ItineraryJson.PAGE);

        ApiResult<ItineraryPageResponse> result = await(cb -> repository.list(2, cb::accept));

        assertTrue(result.isSuccess());
        assertEquals(1, result.getValue().getItems().size());
        assertEquals("Synthetic trip", result.getValue().getItems().get(0).getTitle());
        RecordedRequest recorded = server.takeRequest();
        assertEquals("GET", recorded.getMethod());
        assertEquals("/api/v1/itineraries", recorded.getUrl().encodedPath());
        assertEquals("2", recorded.getUrl().queryParameter("page"));
        assertEquals(String.valueOf(ItineraryRepository.PAGE_SIZE),
                recorded.getUrl().queryParameter("page_size"));
    }

    @Test
    public void list_emptyPage_isSuccess() throws Exception {
        enqueue(200, "{\"items\":[],\"page\":1,\"page_size\":20,\"total_items\":0,"
                + "\"total_pages\":0}");

        ApiResult<ItineraryPageResponse> result = await(cb -> repository.list(1, cb::accept));

        assertTrue(result.isSuccess());
        assertTrue(result.getValue().getItems().isEmpty());
    }

    @Test
    public void get_parsesScheduledAndUnscheduledStops() throws Exception {
        enqueue(200, ItineraryJson.ITINERARY);

        ApiResult<ItineraryResponse> result = await(cb -> repository.get(41, cb::accept));

        assertTrue(result.isSuccess());
        ItineraryResponse itinerary = result.getValue();
        assertEquals(2, itinerary.getDays().get(0).getStops().size());
        assertEquals(101, itinerary.getDays().get(0).getStops().get(0).getStopId());
        assertEquals("CLOSED_ON_ALL_TRIP_DAYS", itinerary.getUnscheduled().get(0).getReason());
        assertEquals("/api/v1/itineraries/41", server.takeRequest().getUrl().encodedPath());
    }

    @Test
    public void rename_patchesTheTitleOnly() throws Exception {
        enqueue(200, ItineraryJson.ITINERARY);

        ApiResult<ItineraryResponse> result =
                await(cb -> repository.rename(41, "New name", cb::accept));

        assertTrue(result.isSuccess());
        RecordedRequest recorded = server.takeRequest();
        assertEquals("PATCH", recorded.getMethod());
        assertEquals("/api/v1/itineraries/41", recorded.getUrl().encodedPath());
        assertEquals("{\"title\":\"New name\"}", recorded.getBody().utf8());
    }

    @Test
    public void saveSchedule_putsTheLayout_keepingExplicitNullOverrides() throws Exception {
        enqueue(200, ItineraryJson.ITINERARY);
        ScheduleUpdateRequest request = new ScheduleUpdateRequest(3, Arrays.asList(
                new ScheduleUpdateRequest.Day(1, "09:00", "18:00", Arrays.asList(102L, 101L),
                        Collections.singletonMap("101", 120)),
                new ScheduleUpdateRequest.Day(2, "10:00", "17:00",
                        Collections.singletonList(103L), Collections.singletonMap("103", null))),
                Collections.singletonList(104L), Collections.emptyList());

        ApiResult<ItineraryResponse> result =
                await(cb -> repository.saveSchedule(41, request, cb::accept));

        assertTrue(result.isSuccess());
        RecordedRequest recorded = server.takeRequest();
        assertEquals("PUT", recorded.getMethod());
        assertEquals("/api/v1/itineraries/41/schedule", recorded.getUrl().encodedPath());
        String body = recorded.getBody().utf8();
        assertTrue(body, body.startsWith("{\"version\":3,"));
        assertTrue(body, body.contains("\"stop_ids\":[102,101]"));
        assertTrue(body, body.contains("\"visit_minutes_overrides\":{\"101\":120}"));
        assertTrue(body, body.contains("\"visit_minutes_overrides\":{\"103\":null}"));
        assertTrue(body, body.contains("\"unscheduled_stop_ids\":[104]"));
        assertTrue(body, body.contains("\"removed_stop_ids\":[]"));
    }

    @Test
    public void saveSchedule_staleVersion_isAVersionConflict() throws Exception {
        enqueueError(409, "VERSION_CONFLICT");

        ApiResult<ItineraryResponse> result = await(cb -> repository.saveSchedule(41,
                new ScheduleUpdateRequest(2, Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList()), cb::accept));

        assertEquals(AppError.Kind.VERSION_CONFLICT, result.getError().getKind());
    }

    @Test
    public void saveSchedule_validationError_keepsFieldsAndCodes() throws Exception {
        enqueue(422, "{\"error\":{\"code\":\"VALIDATION_ERROR\",\"message\":\"m\",\"details\":"
                + "[{\"field\":\"days.1.day_end_time\",\"code\":\"INVALID_TIME_WINDOW\","
                + "\"message\":\"m\"}],\"request_id\":\"r\"}}");

        ApiResult<ItineraryResponse> result = await(cb -> repository.saveSchedule(41,
                new ScheduleUpdateRequest(3, Collections.emptyList(), Collections.emptyList(),
                        Collections.emptyList()), cb::accept));

        AppError error = result.getError();
        assertEquals(AppError.Kind.VALIDATION_ERROR, error.getKind());
        assertEquals("days.1.day_end_time", error.getFieldErrors().get(0).getField());
        assertEquals("INVALID_TIME_WINDOW", error.getFieldErrors().get(0).getCode());
    }

    @Test
    public void get_missingOrNotOwned_isItineraryNotFound() throws Exception {
        enqueueError(404, "ITINERARY_NOT_FOUND");

        ApiResult<ItineraryResponse> result = await(cb -> repository.get(99, cb::accept));

        assertEquals(AppError.Kind.ITINERARY_NOT_FOUND, result.getError().getKind());
    }

    @Test
    public void plannerTimeout_isItsOwnKind() throws Exception {
        enqueueError(503, "PLANNER_TIMEOUT");

        ApiResult<ItineraryResponse> result = await(cb -> repository.get(41, cb::accept));

        assertEquals(AppError.Kind.PLANNER_TIMEOUT, result.getError().getKind());
    }

    @Test
    public void rateLimited_isRateLimited() throws Exception {
        enqueueError(429, "RATE_LIMITED");

        ApiResult<ItineraryResponse> result = await(cb -> repository.get(41, cb::accept));

        assertEquals(AppError.Kind.RATE_LIMITED, result.getError().getKind());
    }

    @Test
    public void expiredAccessToken_isRefreshed_andTheRequestRetried() throws Exception {
        enqueueError(401, "TOKEN_EXPIRED");
        enqueue(200, "{\"tokens\":{\"access_token\":\"access-2\",\"token_type\":\"bearer\","
                + "\"expires_in\":1800,\"refresh_token\":\"refresh-2\","
                + "\"refresh_expires_in\":2592000}}");
        enqueue(200, ItineraryJson.ITINERARY);

        ApiResult<ItineraryResponse> result = await(cb -> repository.get(41, cb::accept));

        assertTrue(result.isSuccess());
        assertEquals("Bearer access-1", server.takeRequest().getHeaders().get("Authorization"));
        assertEquals("/api/v1/auth/refresh", server.takeRequest().getUrl().encodedPath());
        assertEquals("Bearer access-2", server.takeRequest().getHeaders().get("Authorization"));
        assertTrue(repository.hasSession());
    }

    @Test
    public void rejectedRefresh_isSessionExpired() throws Exception {
        enqueueError(401, "TOKEN_EXPIRED");
        enqueueError(401, "REFRESH_TOKEN_INVALID");

        ApiResult<ItineraryResponse> result = await(cb -> repository.get(41, cb::accept));

        assertEquals(AppError.Kind.SESSION_EXPIRED, result.getError().getKind());
        assertFalse(repository.hasSession());
    }

    @Test
    public void serverStopped_isUnreachable() throws Exception {
        server.close();

        ApiResult<ItineraryResponse> result = await(cb -> repository.get(41, cb::accept));

        assertEquals(AppError.Kind.UNREACHABLE, result.getError().getKind());
    }

    @Test
    public void delete_noContent_isSuccess() throws Exception {
        server.enqueue(new MockResponse.Builder().code(204).build());

        ApiResult<Boolean> result = await(cb -> repository.delete(41, cb::accept));

        assertTrue(result.isSuccess());
        RecordedRequest recorded = server.takeRequest();
        assertEquals("DELETE", recorded.getMethod());
        assertEquals("/api/v1/itineraries/41", recorded.getUrl().encodedPath());
    }

    @Test
    public void delete_alreadyGone_isItineraryNotFound() throws Exception {
        enqueueError(404, "ITINERARY_NOT_FOUND");

        ApiResult<Boolean> result = await(cb -> repository.delete(41, cb::accept));

        assertEquals(AppError.Kind.ITINERARY_NOT_FOUND, result.getError().getKind());
    }

    @Test
    public void itineraryWithoutDays_isUnexpected() throws Exception {
        enqueue(200, "{\"id\":41,\"title\":\"t\",\"start_date\":\"2027-01-10\","
                + "\"end_date\":\"2027-01-10\",\"version\":1,\"unscheduled\":[]}");

        ApiResult<ItineraryResponse> result = await(cb -> repository.get(41, cb::accept));

        assertEquals(AppError.Kind.UNEXPECTED, result.getError().getKind());
    }

    @Test
    public void pageWithoutItems_isUnexpected() throws Exception {
        enqueue(200, "{\"page\":1,\"page_size\":20,\"total_items\":0,\"total_pages\":0}");

        ApiResult<ItineraryPageResponse> result = await(cb -> repository.list(1, cb::accept));

        assertEquals(AppError.Kind.UNEXPECTED, result.getError().getKind());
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
