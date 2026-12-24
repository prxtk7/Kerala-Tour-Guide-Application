package com.keralaexplorer.app.data.repository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.model.DestinationDetailResponse;
import com.keralaexplorer.app.data.model.DestinationPageResponse;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.result.ApiResult;
import com.keralaexplorer.app.data.result.AppError;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;

/**
 * Catalogue API client (TECHNICAL_DESIGN §C6, §C7). All destination values are synthetic
 * placeholders, not catalogue data.
 */
public class CatalogueRepositoryTest {

    static final String SUMMARY = "{\"id\":1,\"slug\":\"synthetic-place-a\",\"name\":\"Synthetic Place A\","
            + "\"short_description\":\"Synthetic test entry.\","
            + "\"district\":{\"code\":\"ERNAKULAM\",\"name\":\"Ernakulam\"},"
            + "\"primary_category\":{\"code\":\"TEST\",\"name\":\"Test category\"},"
            + "\"category_codes\":[\"TEST\"],\"latitude\":9.5,\"longitude\":76.5,"
            + "\"visit_minutes\":90,\"visit_duration_basis\":\"CURATED\","
            + "\"opening_hours_status\":\"UNKNOWN\",\"image_url\":null,\"image_alt_text\":null,"
            + "\"is_active\":true,\"future_field\":\"ignored\"}";

    private MockWebServer server;
    private CatalogueRepository repository;

    @Before
    public void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        repository = new CatalogueRepository(ApiClient.create(server.url("/api/v1/").toString()));
    }

    @After
    public void tearDown() {
        server.close();
    }

    @Test
    public void firstPage_withoutFilters_sendsOnlyPaging_andParsesSummaries() throws Exception {
        enqueue(200, "{\"items\":[" + SUMMARY + "],\"page\":1,\"page_size\":20,"
                + "\"total_items\":1,\"total_pages\":1}");

        ApiResult<DestinationPageResponse> result =
                await(cb -> repository.getDestinations(DestinationQuery.ALL, 1, cb::accept));

        assertTrue(result.isSuccess());
        assertEquals(1, result.getValue().getTotalItems());
        assertEquals("Synthetic Place A", result.getValue().getItems().get(0).getName());
        assertEquals("Ernakulam", result.getValue().getItems().get(0).getDistrict().getName());
        assertEquals(Integer.valueOf(90), result.getValue().getItems().get(0).getVisitMinutes());
        RecordedRequest request = server.takeRequest();
        assertEquals("/api/v1/destinations", request.getUrl().encodedPath());
        assertEquals("1", request.getUrl().queryParameter("page"));
        assertEquals("20", request.getUrl().queryParameter("page_size"));
        assertNull(request.getUrl().queryParameter("q"));
        assertNull(request.getUrl().queryParameter("district"));
        assertNull(request.getUrl().queryParameter("category"));
        assertNull(request.getHeaders().get("Authorization"));
    }

    @Test
    public void searchAndFilters_combineInOneRequest() throws Exception {
        enqueue(200, "{\"items\":[],\"page\":2,\"page_size\":20,\"total_items\":0,\"total_pages\":0}");

        ApiResult<DestinationPageResponse> result = await(cb -> repository.getDestinations(
                new DestinationQuery("fort beach", "ERNAKULAM", "HERITAGE"), 2, cb::accept));
        assertTrue(result.isSuccess());

        RecordedRequest request = server.takeRequest();
        assertEquals("fort beach", request.getUrl().queryParameter("q"));
        assertEquals("ERNAKULAM", request.getUrl().queryParameter("district"));
        assertEquals("HERITAGE", request.getUrl().queryParameter("category"));
        assertEquals("2", request.getUrl().queryParameter("page"));
    }

    @Test
    public void forYou_sendsEachPreferredCategory_asARepeatedValue() throws Exception {
        enqueue(200, "{\"items\":[],\"page\":1,\"page_size\":20,\"total_items\":0,\"total_pages\":0}");

        DestinationQuery query = DestinationQuery.ALL.withDistrict("IDUKKI")
                .withForYou(java.util.Arrays.asList("SYNTHETIC_A", "SYNTHETIC_B"));
        ApiResult<DestinationPageResponse> result =
                await(cb -> repository.getDestinations(query, 1, cb::accept));
        assertTrue(result.isSuccess());

        RecordedRequest request = server.takeRequest();
        assertEquals(java.util.Arrays.asList("SYNTHETIC_A", "SYNTHETIC_B"),
                request.getUrl().queryParameterValues("category"));
        assertEquals("IDUKKI", request.getUrl().queryParameter("district"));
    }

    @Test
    public void emptyCatalogue_isASuccessfulEmptyPage() throws Exception {
        enqueue(200, "{\"items\":[],\"page\":1,\"page_size\":20,\"total_items\":0,\"total_pages\":0}");

        ApiResult<DestinationPageResponse> result =
                await(cb -> repository.getDestinations(DestinationQuery.ALL, 1, cb::accept));

        assertTrue(result.isSuccess());
        assertTrue(result.getValue().getItems().isEmpty());
    }

    @Test
    public void malformedPage_isUnexpected() throws Exception {
        enqueue(200, "{\"items\":[{\"id\":0}],\"page\":1,\"page_size\":20,\"total_items\":1,"
                + "\"total_pages\":1}");

        ApiResult<DestinationPageResponse> result =
                await(cb -> repository.getDestinations(DestinationQuery.ALL, 1, cb::accept));

        assertFalse(result.isSuccess());
        assertEquals(AppError.Kind.UNEXPECTED, result.getError().getKind());
    }

    @Test
    public void invalidSearch_isValidationErrorOnQ() throws Exception {
        enqueue(422, "{\"error\":{\"code\":\"VALIDATION_ERROR\",\"message\":\"m\",\"details\":["
                + "{\"field\":\"q\",\"code\":\"QUERY_TOO_SHORT\",\"message\":\"m\"}],"
                + "\"request_id\":\"r\"}}");

        ApiResult<DestinationPageResponse> result = await(cb -> repository.getDestinations(
                DestinationQuery.ALL.withText("a"), 1, cb::accept));

        assertEquals(AppError.Kind.VALIDATION_ERROR, result.getError().getKind());
        assertEquals("q", result.getError().getFieldErrors().get(0).getField());
        assertEquals("QUERY_TOO_SHORT", result.getError().getFieldErrors().get(0).getCode());
    }

    @Test
    public void databaseUnavailable_isServiceUnavailable() throws Exception {
        enqueue(503, "{\"error\":{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"m\","
                + "\"details\":[],\"request_id\":\"r\"}}");

        ApiResult<DestinationPageResponse> result =
                await(cb -> repository.getDestinations(DestinationQuery.ALL, 1, cb::accept));

        assertEquals(AppError.Kind.SERVICE_UNAVAILABLE, result.getError().getKind());
    }

    @Test
    public void serverStopped_isUnreachable() throws Exception {
        String baseUrl = server.url("/api/v1/").toString();
        server.close();
        repository = new CatalogueRepository(ApiClient.create(baseUrl));

        ApiResult<DestinationPageResponse> result =
                await(cb -> repository.getDestinations(DestinationQuery.ALL, 1, cb::accept));

        assertEquals(AppError.Kind.UNREACHABLE, result.getError().getKind());
    }

    @Test
    public void detail_withAllOptionalFieldsNull_parses() throws Exception {
        enqueue(200, SUMMARY.substring(0, SUMMARY.length() - 1) + ",\"description\":null,"
                + "\"location_text\":null,\"categories\":[],\"opening_hours\":[],"
                + "\"closed_days_of_week\":null,\"opening_hours_warning\":\"HOURS_UNKNOWN\","
                + "\"entry_fee\":{\"status\":\"UNKNOWN\",\"domestic_adult_inr\":null,"
                + "\"foreign_adult_inr\":null},\"website_url\":null,\"notes\":null,\"image\":null,"
                + "\"source\":{\"name\":\"Synthetic source\",\"url\":null,\"retrieved_on\":null},"
                + "\"last_verified_on\":null}");

        ApiResult<DestinationDetailResponse> result =
                await(cb -> repository.getDestination(1, cb::accept));

        assertTrue(result.isSuccess());
        DestinationDetailResponse detail = result.getValue();
        assertNull(detail.getDescription());
        assertNull(detail.getImage());
        assertNull(detail.getClosedDaysOfWeek());
        assertEquals("UNKNOWN", detail.getEntryFee().getStatus());
        assertNull(detail.getLastVerifiedOn());
        assertEquals("/api/v1/destinations/1", server.takeRequest().getUrl().encodedPath());
    }

    @Test
    public void unknownDestination_isNotFound() throws Exception {
        enqueue(404, "{\"error\":{\"code\":\"DESTINATION_NOT_FOUND\",\"message\":\"m\","
                + "\"details\":[],\"request_id\":\"r\"}}");

        ApiResult<DestinationDetailResponse> result =
                await(cb -> repository.getDestination(99, cb::accept));

        assertEquals(AppError.Kind.NOT_FOUND, result.getError().getKind());
    }

    @Test
    public void markers_parse_andSkipUnplaceableItems() throws Exception {
        enqueue(200, "{\"items\":["
                + "{\"id\":1,\"name\":\"Synthetic A\",\"latitude\":9.5,\"longitude\":76.5,"
                + "\"primary_category_code\":\"TEST\"},"
                + "{\"id\":2,\"name\":\"No coordinates\",\"latitude\":null,\"longitude\":null,"
                + "\"primary_category_code\":\"TEST\"},"
                + "{\"id\":3,\"name\":\"Synthetic C\",\"latitude\":10.0,\"longitude\":76.0,"
                + "\"primary_category_code\":null,\"future\":1}]}");

        ApiResult<List<com.keralaexplorer.app.data.model.DestinationMarker>> result =
                await(cb -> repository.getMarkers(cb::accept));

        assertTrue(result.isSuccess());
        assertEquals(2, result.getValue().size());
        assertEquals(3, result.getValue().get(1).getId());
        RecordedRequest request = server.takeRequest();
        assertEquals("/api/v1/destinations/markers", request.getUrl().encodedPath());
        assertNull(request.getHeaders().get("Authorization"));
    }

    @Test
    public void emptyMarkers_isAnEmptyList_andMalformedIsUnexpected() throws Exception {
        enqueue(200, "{\"items\":[]}");
        enqueue(200, "{\"markers\":[]}");

        ApiResult<List<com.keralaexplorer.app.data.model.DestinationMarker>> empty =
                await(cb -> repository.getMarkers(cb::accept));
        ApiResult<List<com.keralaexplorer.app.data.model.DestinationMarker>> malformed =
                await(cb -> repository.getMarkers(cb::accept));

        assertTrue(empty.isSuccess());
        assertTrue(empty.getValue().isEmpty());
        assertEquals(AppError.Kind.UNEXPECTED, malformed.getError().getKind());
    }

    @Test
    public void districtsAndCategories_parse_andSkipIncompleteEntries() throws Exception {
        enqueue(200, "[{\"code\":\"ERNAKULAM\",\"name\":\"Ernakulam\"},{\"code\":\"\"}]");
        enqueue(200, "[{\"code\":\"TEST\",\"name\":\"Test category\",\"default_visit_minutes\":60,"
                + "\"display_order\":1}]");

        ApiResult<List<CodeName>> districts = await(cb -> repository.getDistricts(cb::accept));
        ApiResult<List<CodeName>> categories = await(cb -> repository.getCategories(cb::accept));

        assertEquals(1, districts.getValue().size());
        assertEquals("ERNAKULAM", districts.getValue().get(0).getCode());
        assertEquals("Test category", categories.getValue().get(0).getName());
    }

    @Test
    public void emptyCategories_isAnEmptyList() throws Exception {
        enqueue(200, "[]");

        ApiResult<List<CodeName>> categories = await(cb -> repository.getCategories(cb::accept));

        assertTrue(categories.isSuccess());
        assertTrue(categories.getValue().isEmpty());
    }

    private void enqueue(int code, String body) {
        server.enqueue(new MockResponse.Builder()
                .code(code)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build());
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
