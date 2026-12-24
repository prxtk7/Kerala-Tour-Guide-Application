package com.keralaexplorer.app.ui.itinerary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.network.LoopbackSocketFactoryAccess;
import com.keralaexplorer.app.data.selection.SelectionStorage;
import com.keralaexplorer.app.data.selection.SelectionStore;
import com.keralaexplorer.app.ui.account.AccountActivity;
import com.keralaexplorer.app.ui.auth.LoginActivity;
import com.keralaexplorer.app.ui.selection.SelectionActivity;
import com.keralaexplorer.app.ui.theme.ThemeChecks;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.HttpUrl;

/**
 * Phase 8 (M7) on the device against MockWebServer: creating an itinerary from the selection,
 * the multi-day day view (scheduled and unscheduled stops, "Est." travel, feasibility and
 * warnings), the saved list, schedule editing with version conflicts and validation errors,
 * renaming, deleting, session expiry and refresh, network failure, dark theme and 200 % text.
 * Every destination, itinerary and account is a synthetic placeholder, not catalogue data.
 */
@RunWith(AndroidJUnit4.class)
public class ItineraryInstrumentedTest {

    private static final long TIMEOUT_MS = 15_000;
    private static final String ITINERARY_PATH = "/api/v1/itineraries/41";

    private static final String PREFERENCES = "{\"preferred_category_codes\":[],"
            + "\"pace\":\"RELAXED\",\"default_day_start_time\":\"08:30\","
            + "\"default_day_end_time\":\"18:30\",\"questionnaire_completed\":true}";
    private static final String MARKERS = "{\"items\":[{\"id\":1,\"name\":\"Synthetic Fort A\","
            + "\"latitude\":10.01,\"longitude\":76.31,\"primary_category_code\":null},"
            + "{\"id\":2,\"name\":\"Synthetic Beach B\",\"latitude\":10.05,\"longitude\":76.35,"
            + "\"primary_category_code\":null}]}";
    private static final String USER = "{\"id\":17,\"email\":\"traveller@example.com\","
            + "\"display_name\":\"Synthetic User\",\"questionnaire_completed\":true,"
            + "\"created_at\":\"2027-01-02T10:00:00Z\"}";
    private static final String EMPTY_PAGE = "{\"items\":[],\"page\":1,\"page_size\":20,"
            + "\"total_items\":0,\"total_pages\":0}";
    private static final String TOKENS = "{\"tokens\":{\"access_token\":\"access-2\","
            + "\"token_type\":\"bearer\",\"expires_in\":1800,\"refresh_token\":\"refresh-2\","
            + "\"refresh_expires_in\":2592000}}";

    // Server behaviour, changed by the tests.
    private volatile String itinerary = SyntheticItinerary.ITINERARY;
    private volatile String page = SyntheticItinerary.PAGE;
    private volatile int generateStatus;
    private volatile String generateError;
    private volatile boolean conflictNext;
    private volatile boolean invalidWindowNext;
    private volatile boolean deleted;
    private volatile boolean sessionRejected;
    private volatile boolean expireOnce;
    /** When set, the server holds the generate request until it is counted down. */
    @Nullable
    private volatile CountDownLatch generateGate;

    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private MockWebServer server;
    private AppContainer original;
    private final MemoryTokenStore tokens = new MemoryTokenStore();
    private SelectionStore selection;

    @Before
    public void setUp() throws Exception {
        tokens.save(new StoredTokens("access-1", "refresh-1"));
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @NonNull
            @Override
            public MockResponse dispatch(@NonNull RecordedRequest request) {
                requests.add(request);
                return respond(request);
            }
        });
        server.start(InetAddress.getLoopbackAddress(), 0);
        String baseUrl = new HttpUrl.Builder().scheme("http").host("10.0.2.2")
                .port(server.getPort()).encodedPath("/api/v1/").build().toString();
        original = AppContainer.get();
        selection = new SelectionStore(new SelectionStorage.InMemory());
        AppContainer.replaceForTesting(new AppContainer(tokens, selection, baseUrl,
                ApiClient.newClientBuilder()
                        .socketFactory(LoopbackSocketFactoryAccess.create(server.getPort()))
                        .build()));
    }

    @After
    public void tearDown() {
        CountDownLatch gate = generateGate;
        if (gate != null) {
            gate.countDown();
        }
        AppContainer.replaceForTesting(original);
        server.close();
    }

    @NonNull
    private MockResponse respond(@NonNull RecordedRequest request) {
        String path = request.getUrl().encodedPath();
        String method = request.getMethod();
        if (path.startsWith("/api/v1/itineraries") || path.startsWith("/api/v1/users")
                || path.startsWith("/api/v1/destinations")) {
            if (sessionRejected) {
                return error(401, "TOKEN_EXPIRED");
            }
            if (expireOnce && "Bearer access-1".equals(request.getHeaders().get("Authorization"))) {
                return error(401, "TOKEN_EXPIRED");
            }
        }
        switch (path) {
            case "/api/v1/auth/refresh":
                if (expireOnce) {
                    expireOnce = false;
                    return json(200, TOKENS);
                }
                return error(401, "REFRESH_TOKEN_INVALID");
            case "/api/v1/users/me/preferences":
                return json(200, PREFERENCES);
            case "/api/v1/destinations/markers":
                return json(200, MARKERS);
            case "/api/v1/users/me":
                return json(200, USER);
            case "/api/v1/itineraries/generate":
                CountDownLatch gate = generateGate;
                if (gate != null) {
                    try {
                        gate.await(TIMEOUT_MS, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                if (generateStatus != 0) {
                    return generateError != null ? json(generateStatus, generateError)
                            : error(generateStatus, "PLANNER_TIMEOUT");
                }
                return json(201, itinerary);
            case "/api/v1/itineraries":
                return json(200, page);
            case ITINERARY_PATH:
                if (deleted) {
                    return error(404, "ITINERARY_NOT_FOUND");
                }
                if ("DELETE".equals(method)) {
                    deleted = true;
                    return new MockResponse.Builder().code(204).build();
                }
                if ("PATCH".equals(method)) {
                    try {
                        String title = new JSONObject(request.getBody().utf8()).getString("title");
                        itinerary = itinerary.replace("\"title\":\"Synthetic trip\"",
                                "\"title\":\"" + title + "\"");
                    } catch (Exception e) {
                        return error(422, "VALIDATION_ERROR");
                    }
                }
                return json(200, itinerary);
            case ITINERARY_PATH + "/schedule":
                if (conflictNext) {
                    conflictNext = false;
                    // Someone else saved meanwhile: the server's copy is now version 4.
                    itinerary = itinerary.replace("\"version\":3", "\"version\":4");
                    return error(409, "VERSION_CONFLICT");
                }
                if (invalidWindowNext) {
                    invalidWindowNext = false;
                    return json(422, "{\"error\":{\"code\":\"VALIDATION_ERROR\",\"message\":\"m\","
                            + "\"details\":[{\"field\":\"days.1.day_end_time\","
                            + "\"code\":\"INVALID_TIME_WINDOW\",\"message\":\"m\"}],"
                            + "\"request_id\":\"r\"}}");
                }
                itinerary = itinerary.replace("\"version\":3", "\"version\":4");
                return json(200, itinerary);
            default:
                return error(404, "NOT_FOUND");
        }
    }

    // ------------------------------------------------------------------ generation (FR-050)

    @Test
    public void selection_createItinerary_generatesWithPreferencesAndOpensTheDayView()
            throws Exception {
        selection.add(1);
        selection.add(2);
        try (ActivityScenario<SelectionActivity> ignored = ActivityScenario.launch(
                SelectionActivity.intent(context()))) {
            SelectionActivity list = waitForActivity(SelectionActivity.class);
            waitUntil(() -> list.findViewById(R.id.createButton).isShown()
                    && list.findViewById(R.id.createButton).isEnabled());
            onMain(() -> list.findViewById(R.id.createButton).performClick());

            ItineraryFormActivity form = waitForActivity(ItineraryFormActivity.class);
            waitUntil(() -> form.findViewById(R.id.content).getVisibility() == View.VISIBLE);
            ViewGroup rows = form.findViewById(R.id.destinationRows);
            assertEquals(2, rows.getChildCount());
            assertEquals(form.getString(R.string.itinerary_form_default_name),
                    text(form, R.id.titleInput));
            assertTrue(((CompoundButton) form.findViewById(R.id.paceRelaxed)).isChecked());
            assertNoTouchProblems(form);

            onMain(() -> {
                CompoundButton high = (CompoundButton) ((ViewGroup) rows.getChildAt(0)).getChildAt(1);
                assertEquals(form.getString(R.string.itinerary_form_high_priority_description,
                        "Synthetic Fort A"), high.getContentDescription().toString());
                assertEquals(form.getString(R.string.itinerary_form_not_checked),
                        String.valueOf(ViewCompat.getStateDescription(high)));
                high.performClick();
                ((EditText) form.findViewById(R.id.startLabelInput)).setText("Synthetic base");
                formViewModel(form).edit(f -> f.setStartLocation(10.0, 76.3));
                form.findViewById(R.id.generateButton).performClick();
            });

            ItineraryActivity day = waitForActivity(ItineraryActivity.class);
            JSONObject body = new JSONObject(
                    lastRequest("POST", "/api/v1/itineraries/generate").getBody().utf8());
            assertEquals("Kerala trip", body.getString("title"));
            assertEquals("RELAXED", body.getString("pace"));
            assertEquals("08:30", body.getString("default_day_start_time"));
            assertEquals("18:30", body.getString("default_day_end_time"));
            assertEquals("BASE_CAMP", body.getString("trip_style"));
            assertEquals("Synthetic base", body.getJSONObject("start_location").getString("label"));
            JSONArray destinations = body.getJSONArray("destinations");
            assertEquals(2, destinations.length());
            assertEquals(1, destinations.getJSONObject(0).getLong("destination_id"));
            assertEquals("HIGH", destinations.getJSONObject(0).getString("priority"));
            assertEquals("NORMAL", destinations.getJSONObject(1).getString("priority"));
            waitForContent(day);
        }
    }

    @Test
    public void selection_asGuest_explainsThatItinerariesNeedAnAccount() {
        tokens.clear();
        selection.add(1);
        try (ActivityScenario<SelectionActivity> ignored = ActivityScenario.launch(
                SelectionActivity.intent(context()))) {
            SelectionActivity list = waitForActivity(SelectionActivity.class);
            waitUntil(() -> list.findViewById(R.id.createNote).isShown());
            assertEquals(list.getString(R.string.selection_create_guest), text(list, R.id.createNote));
            assertEquals(View.GONE, list.findViewById(R.id.createButton).getVisibility());
        }
    }

    @Test
    public void form_problemsAreShown_andNothingIsSent() {
        selection.add(1);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = waitForActivity(ItineraryFormActivity.class);
            waitUntil(() -> form.findViewById(R.id.content).getVisibility() == View.VISIBLE);
            onMain(() -> form.findViewById(R.id.generateButton).performClick());

            waitUntil(() -> form.findViewById(R.id.startError).getVisibility() == View.VISIBLE);
            assertEquals(form.getString(R.string.itinerary_problem_start_missing),
                    text(form, R.id.startError));
            assertEquals(form.getString(R.string.itinerary_form_fix), text(form, R.id.generateError));
            assertEquals(0, count("POST", "/api/v1/itineraries/generate"));
        }
    }

    @Test
    public void form_approxDirectDistance_appearsOnceAStartPointIsChosen() {
        selection.add(1);
        selection.add(2);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = waitForActivity(ItineraryFormActivity.class);
            waitUntil(() -> form.findViewById(R.id.content).getVisibility() == View.VISIBLE);
            ViewGroup rows = form.findViewById(R.id.destinationRows);
            assertEquals(null, rows.getChildAt(0).findViewById(R.id.directDistance));
            assertEquals(form.getString(R.string.itinerary_form_direct_distance_none),
                    text(form, R.id.directDistanceNote));

            onMain(() -> formViewModel(form).edit(f -> f.setStartLocation(10.0, 76.3)));

            waitUntil(() -> rows.getChildAt(0).findViewById(R.id.directDistance) != null);
            String expected = ItineraryText.distance(form.getResources(),
                    DirectDistance.meters(10.0, 76.3, 10.01, 76.31));
            TextView first = rows.getChildAt(0).findViewById(R.id.directDistance);
            assertEquals(form.getString(R.string.itinerary_form_direct_distance, expected),
                    first.getText().toString());
            assertTrue(first.getText().toString().startsWith("Approx. direct distance"));
            String description = first.getContentDescription().toString();
            assertTrue(description, description.startsWith("Synthetic Fort A")
                    && description.contains("not a road distance"));
            TextView second = rows.getChildAt(1).findViewById(R.id.directDistance);
            assertEquals(form.getString(R.string.itinerary_form_direct_distance,
                    ItineraryText.distance(form.getResources(),
                            DirectDistance.meters(10.0, 76.3, 10.05, 76.35))),
                    second.getText().toString());
            assertEquals(form.getString(R.string.itinerary_form_direct_distance_note),
                    text(form, R.id.directDistanceNote));
            assertEquals(0, count("POST", "/api/v1/routes/matrix"));
        }
    }

    @Test
    public void form_serverValidationError_isShownAtTheField() {
        generateStatus = 422;
        generateError = "{\"error\":{\"code\":\"VALIDATION_ERROR\",\"message\":\"m\",\"details\":"
                + "[{\"field\":\"start_location\",\"code\":\"OUTSIDE_SERVICE_AREA\","
                + "\"message\":\"m\"}],\"request_id\":\"r\"}}";
        selection.add(1);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.findViewById(R.id.generateButton).performClick());

            waitUntil(() -> form.findViewById(R.id.startError).getVisibility() == View.VISIBLE);
            assertEquals(form.getString(R.string.itinerary_problem_outside_area),
                    text(form, R.id.startError));
            assertTrue(form.findViewById(R.id.generateButton).isEnabled());
        }
    }

    @Test
    public void form_plannerTimeout_keepsTheAnswers_andTryingAgainSucceeds() {
        generateStatus = 503;
        selection.add(1);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.findViewById(R.id.generateButton).performClick());

            waitUntil(() -> form.findViewById(R.id.generateError).getVisibility() == View.VISIBLE
                    && text(form, R.id.generateError)
                    .equals(form.getString(R.string.error_planner_timeout)));
            assertEquals("Synthetic base", text(form, R.id.startLabelInput));

            generateStatus = 0;
            onMain(() -> form.findViewById(R.id.generateButton).performClick());
            waitForContent(waitForActivity(ItineraryActivity.class));
            assertEquals(2, count("POST", "/api/v1/itineraries/generate"));
        }
    }

    // ------------------------------------------------------------------ completion and selection

    @Test
    public void generate_success_showsTheCompletion_andEmptiesTheSelection_withLeftOutIds()
            throws Exception {
        selection.add(1);
        selection.add(2);
        selection.add(7); // not among the markers: no longer listed, so left out
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            assertEquals(View.VISIBLE, form.findViewById(R.id.leftOut).getVisibility());
            onMain(() -> form.findViewById(R.id.generateButton).performClick());

            ItineraryActivity day = waitForContent(waitForActivity(ItineraryActivity.class));
            // Only the listed destinations are sent; the left-out one never is.
            JSONArray sent = new JSONObject(lastRequest("POST", "/api/v1/itineraries/generate")
                    .getBody().utf8()).getJSONArray("destinations");
            assertEquals(2, sent.length());
            assertEquals(1, sent.getJSONObject(0).getLong("destination_id"));
            assertEquals(2, sent.getJSONObject(1).getLong("destination_id"));
            // Saved: the submitted and the left-out IDs leave the selection.
            assertEquals(0, selection.size());

            assertEquals(View.VISIBLE, day.findViewById(R.id.completionBar).getVisibility());
            assertEquals(day.getString(R.string.itinerary_created_saved),
                    text(day, R.id.completionMessage));
            assertEquals("View My Itineraries", text(day, R.id.viewItinerariesButton));
            assertTrue(day.findViewById(R.id.viewItinerariesButton).isEnabled());
            assertNoTouchProblems(day);
            assertEquals(1, count("POST", "/api/v1/itineraries/generate"));
        }
    }

    @Test
    public void generate_keepsDestinationsSelectedAfterTheSnapshot() {
        selection.add(1);
        generateGate = new CountDownLatch(1);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.findViewById(R.id.generateButton).performClick());
            waitUntil(() -> count("POST", "/api/v1/itineraries/generate") == 1);

            selection.add(2); // selected while the request is on its way
            generateGate.countDown();

            waitForContent(waitForActivity(ItineraryActivity.class));
            assertEquals(Collections.singletonList(2L), selection.getIds());
        }
    }

    @Test
    public void generate_failure_keepsTheSelection() {
        generateStatus = 503;
        selection.add(1);
        selection.add(7);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.findViewById(R.id.generateButton).performClick());

            waitUntil(() -> form.findViewById(R.id.generateError).getVisibility() == View.VISIBLE);
            assertEquals(Arrays.asList(1L, 7L), selection.getIds());
            assertFalse(form.isFinishing());
        }
    }

    @Test
    public void generate_validationError_keepsTheSelection() {
        generateStatus = 422;
        generateError = "{\"error\":{\"code\":\"VALIDATION_ERROR\",\"message\":\"m\",\"details\":"
                + "[{\"field\":\"start_location\",\"code\":\"OUTSIDE_SERVICE_AREA\","
                + "\"message\":\"m\"}],\"request_id\":\"r\"}}";
        selection.add(1);
        selection.add(2);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.findViewById(R.id.generateButton).performClick());

            waitUntil(() -> form.findViewById(R.id.startError).getVisibility() == View.VISIBLE);
            assertEquals(Arrays.asList(1L, 2L), selection.getIds());
        }
    }

    @Test
    public void back_whenNotGenerating_leavesTheFormAtOnce() {
        selection.add(1);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.getOnBackPressedDispatcher().onBackPressed());

            waitUntil(form::isFinishing);
            assertNull(form.getLeaveDialogForTesting());
            assertEquals(0, count("POST", "/api/v1/itineraries/generate"));
        }
    }

    @Test
    public void backWhileGenerating_asksFirst_andKeepWaitingFinishesTheTrip() {
        selection.add(1);
        generateGate = new CountDownLatch(1);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.findViewById(R.id.generateButton).performClick());
            waitUntil(() -> count("POST", "/api/v1/itineraries/generate") == 1);

            onMain(() -> form.getOnBackPressedDispatcher().onBackPressed());
            waitUntil(() -> form.getLeaveDialogForTesting() != null
                    && form.getLeaveDialogForTesting().isShowing());
            assertFalse(form.isFinishing());
            onMain(() -> form.getLeaveDialogForTesting().getButton(AlertDialog.BUTTON_NEGATIVE)
                    .performClick());
            assertFalse(form.isFinishing());

            generateGate.countDown();
            ItineraryActivity day = waitForContent(waitForActivity(ItineraryActivity.class));
            assertEquals(View.VISIBLE, day.findViewById(R.id.completionBar).getVisibility());
            assertEquals(0, selection.size());
            assertEquals(1, count("POST", "/api/v1/itineraries/generate"));
        }
    }

    @Test
    public void upWhileGenerating_asksFirst_andLeavingKeepsTheSelection() throws Exception {
        selection.add(1);
        selection.add(2);
        generateGate = new CountDownLatch(1);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.findViewById(R.id.generateButton).performClick());
            waitUntil(() -> count("POST", "/api/v1/itineraries/generate") == 1);

            clickUp(form);
            waitUntil(() -> form.getLeaveDialogForTesting() != null
                    && form.getLeaveDialogForTesting().isShowing());
            assertFalse(form.isFinishing());
            onMain(() -> form.getLeaveDialogForTesting().getButton(AlertDialog.BUTTON_POSITIVE)
                    .performClick());
            waitUntil(form::isDestroyed);

            // The server still answers the request it received (it may have saved the trip),
            // but this device stopped waiting: nothing opens and the selection is kept.
            generateGate.countDown();
            Thread.sleep(1_000);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(Arrays.asList(1L, 2L), selection.getIds());
            assertNoResumed(ItineraryActivity.class);
            assertEquals(1, count("POST", "/api/v1/itineraries/generate"));
        }
    }

    @Test
    public void rotationWhileGenerating_keepsOneRequest_andTheBackGuard() {
        selection.add(1);
        generateGate = new CountDownLatch(1);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.findViewById(R.id.generateButton).performClick());
            waitUntil(() -> count("POST", "/api/v1/itineraries/generate") == 1);

            onMain(form::recreate);
            ItineraryFormActivity rotated = waitForNewActivity(ItineraryFormActivity.class, form);
            onMain(() -> rotated.getOnBackPressedDispatcher().onBackPressed());
            waitUntil(() -> rotated.getLeaveDialogForTesting() != null
                    && rotated.getLeaveDialogForTesting().isShowing());
            onMain(() -> rotated.getLeaveDialogForTesting()
                    .getButton(AlertDialog.BUTTON_NEGATIVE).performClick());

            generateGate.countDown();
            waitForContent(waitForActivity(ItineraryActivity.class));
            assertEquals(1, count("POST", "/api/v1/itineraries/generate"));
            assertEquals(0, selection.size());
        }
    }

    @Test
    public void completion_survivesRotation_withoutSendingAgain() {
        selection.add(1);
        try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.findViewById(R.id.generateButton).performClick());
            ItineraryActivity day = waitForContent(waitForActivity(ItineraryActivity.class));

            onMain(day::recreate);
            ItineraryActivity rotated =
                    waitForContent(waitForNewActivity(ItineraryActivity.class, day));
            assertEquals(View.VISIBLE, rotated.findViewById(R.id.completionBar).getVisibility());
            assertEquals("View My Itineraries", text(rotated, R.id.viewItinerariesButton));
            assertEquals(1, count("POST", "/api/v1/itineraries/generate"));
        }
    }

    @Test
    public void completion_viewMyItineraries_opensTheListAboveHome_andBackGoesHome() {
        selection.add(1);
        try (ActivityScenario<SelectionActivity> ignored = ActivityScenario.launch(
                SelectionActivity.intent(context()))) {
            SelectionActivity picked = waitForActivity(SelectionActivity.class);
            waitUntil(() -> picked.findViewById(R.id.createButton).isShown()
                    && picked.findViewById(R.id.createButton).isEnabled());
            onMain(() -> picked.findViewById(R.id.createButton).performClick());
            ItineraryFormActivity form = readyForm();
            onMain(() -> form.findViewById(R.id.generateButton).performClick());
            ItineraryActivity day = waitForContent(waitForActivity(ItineraryActivity.class));

            onMain(() -> day.findViewById(R.id.viewItinerariesButton).performClick());

            ItineraryListActivity saved = waitForActivity(ItineraryListActivity.class);
            RecyclerView rows = saved.findViewById(R.id.list);
            waitUntil(() -> rows.isShown() && rows.getChildCount() > 0);
            // The old selection, form and day view are gone from the back stack.
            waitUntil(() -> picked.isDestroyed() && form.isDestroyed() && day.isDestroyed());

            onMain(() -> saved.getOnBackPressedDispatcher().onBackPressed());
            AccountActivity home = waitForActivity(AccountActivity.class);
            waitUntil(saved::isDestroyed);
            // Navigation only: the one generate request is the only change sent.
            assertEquals(1, count("POST", "/api/v1/itineraries/generate"));
            assertEquals(1, writes());
            onMain(home::finish);
        }
    }

    @Test
    public void existingItinerary_hasNoCompletionAction() {
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            ItineraryActivity screen = waitForContent(waitForActivity(ItineraryActivity.class));
            assertEquals(View.GONE, screen.findViewById(R.id.completionBar).getVisibility());
        }
    }

    @Test
    public void list_opensAnItinerary_withoutTheCompletionAction() {
        try (ActivityScenario<ItineraryListActivity> ignored = launchList()) {
            ItineraryListActivity screen = waitForActivity(ItineraryListActivity.class);
            RecyclerView list = screen.findViewById(R.id.list);
            waitUntil(() -> list.isShown() && list.getChildCount() > 0);
            View card = row(list, 0);
            onMain(() -> card.findViewById(R.id.card).performClick());

            ItineraryActivity day = waitForContent(waitForActivity(ItineraryActivity.class));
            assertEquals(View.GONE, day.findViewById(R.id.completionBar).getVisibility());
            // Its toolbar actions are unchanged.
            onMain(() -> {
                Toolbar toolbar = day.findViewById(R.id.toolbar);
                assertTrue(toolbar.getMenu().findItem(R.id.action_edit).isVisible());
                assertTrue(toolbar.getMenu().findItem(R.id.action_rename).isVisible());
                assertTrue(toolbar.getMenu().findItem(R.id.action_delete).isVisible());
            });
        }
    }

    // ------------------------------------------------------------------ day view (FR-052, FR-053)

    @Test
    public void dayView_showsDaysStopsEstimatesWarningsAndUnscheduled() {
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            ItineraryActivity screen = waitForContent(waitForActivity(ItineraryActivity.class));
            RecyclerView list = screen.findViewById(R.id.list);
            assertEquals(10, list.getAdapter().getItemCount());

            View header = row(list, 0);
            assertEquals(View.VISIBLE, header.findViewById(R.id.estimatesBanner).getVisibility());
            assertEquals(screen.getString(R.string.feasibility_warnings),
                    text(header, R.id.feasibilityTitle));
            assertTrue(text(header, R.id.heuristicNote).length() > 0);

            View day1 = row(list, 1);
            assertTrue(text(day1, R.id.title).startsWith("Day 1"));
            View first = row(list, 2);
            assertEquals("Synthetic Fort A", text(first, R.id.name));
            assertEquals(View.VISIBLE, first.findViewById(R.id.badge).getVisibility());
            assertEquals("Est.", text(first, R.id.badge));
            // The stop row includes the leg layout as R.id.leg (the include's id replaces legRow).
            String legDescription = first.findViewById(R.id.leg).getContentDescription()
                    .toString();
            assertTrue(legDescription, legDescription.contains("not a road travel time"));
            assertEquals(View.VISIBLE, first.findViewById(R.id.wait).getVisibility());
            assertTrue(text(first, R.id.wait).startsWith("Est."));
            assertEquals(View.VISIBLE, first.findViewById(R.id.priority).getVisibility());

            // Planned 600 min, listed 720 min: the planned value is not called curated.
            View capped = row(list, 3);
            assertEquals(screen.getString(R.string.itinerary_visit_length,
                    ItineraryText.duration(screen.getResources(), 600)),
                    text(capped, R.id.visitLength));
            assertEquals(View.VISIBLE, capped.findViewById(R.id.visitListed).getVisibility());
            // The cap is disclosed as an INFO line, read with the stop's details.
            ViewGroup cappedIssues = capped.findViewById(R.id.issues);
            assertEquals(2, cappedIssues.getChildCount());
            assertEquals(screen.getString(R.string.issue_line,
                    screen.getString(R.string.severity_info),
                    screen.getString(R.string.issue_visit_duration_capped)),
                    ((TextView) cappedIssues.getChildAt(0)).getText().toString());

            View returnLeg = row(list, 4);
            assertEquals(View.VISIBLE, returnLeg.findViewById(R.id.badge).getVisibility());

            View day2 = row(list, 5);
            assertTrue(text(day2, R.id.title).startsWith("Day 2"));
            View userSet = row(list, 6);
            assertEquals(screen.getString(R.string.itinerary_visit_length_yours,
                    ItineraryText.duration(screen.getResources(), 45)),
                    text(userSet, R.id.visitLength));
            assertEquals(View.GONE, userSet.findViewById(R.id.visitListed).getVisibility());

            View unscheduled = row(list, 9);
            assertEquals("Synthetic Museum D", text(unscheduled, R.id.name));
            assertEquals(screen.getString(R.string.reason_closed_on_all_trip_days),
                    text(unscheduled, R.id.reason));
            assertNoTouchProblems(screen);
        }
    }

    @Test
    public void dayMap_listsTheVisitingOrderAsText() {
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            ItineraryActivity screen = waitForContent(waitForActivity(ItineraryActivity.class));
            View day1 = row(screen.findViewById(R.id.list), 1);
            onMain(() -> day1.findViewById(R.id.mapButton).performClick());

            DayMapActivity map = waitForActivity(DayMapActivity.class);
            String legend = text(map, R.id.legend);
            assertTrue(legend, legend.indexOf("Synthetic Fort A") < legend.indexOf("Synthetic Beach B"));
            assertTrue(legend, legend.contains("Synthetic base"));
            assertNotNull(map.findViewById(R.id.mapView).getContentDescription());
            assertTrue(text(map, R.id.osmAttribution).length() > 0);
        }
    }

    // ------------------------------------------------------------------ list (FR-055)

    @Test
    public void list_empty_offersTheSelection() {
        page = EMPTY_PAGE;
        try (ActivityScenario<ItineraryListActivity> ignored = launchList()) {
            ItineraryListActivity screen = waitForActivity(ItineraryListActivity.class);
            waitUntil(() -> text(screen, R.id.stateTitle)
                    .equals(screen.getString(R.string.itineraries_empty_title)));
            onMain(() -> screen.findViewById(R.id.stateAction).performClick());
            waitForActivity(SelectionActivity.class);
        }
    }

    @Test
    public void list_opensAnItinerary() {
        try (ActivityScenario<ItineraryListActivity> ignored = launchList()) {
            ItineraryListActivity screen = waitForActivity(ItineraryListActivity.class);
            RecyclerView list = screen.findViewById(R.id.list);
            waitUntil(() -> list.isShown() && list.getChildCount() > 0);
            View card = row(list, 0);
            assertEquals("Synthetic trip", text(card, R.id.title));
            assertNoTouchProblems(screen);
            onMain(() -> card.findViewById(R.id.card).performClick());
            waitForContent(waitForActivity(ItineraryActivity.class));
        }
    }

    @Test
    public void list_networkFailure_showsRetry() {
        server.close();
        try (ActivityScenario<ItineraryListActivity> ignored = launchList()) {
            ItineraryListActivity screen = waitForActivity(ItineraryListActivity.class);
            waitUntil(() -> text(screen, R.id.stateTitle)
                    .equals(screen.getString(R.string.itineraries_error_title)));
            assertEquals(screen.getString(R.string.error_unreachable), text(screen, R.id.stateMessage));
            assertEquals(View.VISIBLE, screen.findViewById(R.id.stateAction).getVisibility());
        }
    }

    // ------------------------------------------------------------------ editing (FR-054)

    @Test
    public void edit_reorderAndSave_putsTheLayout_andTheDayViewReloads() throws Exception {
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            ScheduleEditActivity editor = openEditor();
            assertNoTouchProblems(editor);
            clickOnStop(editor, "Synthetic Fort A", R.id.down);
            onMain(() -> editor.findViewById(R.id.saveButton).performClick());

            waitForContent(waitForActivity(ItineraryActivity.class));
            JSONObject body = new JSONObject(
                    lastRequest("PUT", ITINERARY_PATH + "/schedule").getBody().utf8());
            assertEquals(3, body.getInt("version"));
            JSONArray day1 = body.getJSONArray("days").getJSONObject(0).getJSONArray("stop_ids");
            assertEquals(102, day1.getLong(0));
            assertEquals(101, day1.getLong(1));
            assertEquals(104, body.getJSONArray("unscheduled_stop_ids").getLong(0));
            waitUntil(() -> count("GET", ITINERARY_PATH) >= 3); // view, editor, reload
        }
    }

    @Test
    public void edit_versionConflict_isNotOverwritten_andReloadLatestFetchesIt() {
        conflictNext = true;
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            ScheduleEditActivity editor = openEditor();
            clickOnStop(editor, "Synthetic Fort A", R.id.down);
            int gets = count("GET", ITINERARY_PATH);
            onMain(() -> editor.findViewById(R.id.saveButton).performClick());

            waitUntil(() -> editor.getDialogForTesting() != null
                    && editor.getDialogForTesting().isShowing());
            assertEquals(View.VISIBLE, editor.findViewById(R.id.reloadButton).getVisibility());
            assertEquals(editor.getString(R.string.error_version_conflict),
                    text(editor, R.id.saveError));
            onMain(() -> editor.getDialogForTesting().getButton(AlertDialog.BUTTON_POSITIVE)
                    .performClick());

            waitUntil(() -> count("GET", ITINERARY_PATH) > gets
                    && editor.findViewById(R.id.reloadButton).getVisibility() == View.GONE);
            assertEquals(1, count("PUT", ITINERARY_PATH + "/schedule"));
            assertFalse(editor.isFinishing());
        }
    }

    @Test
    public void edit_validationError_namesTheDay() {
        invalidWindowNext = true;
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            ScheduleEditActivity editor = openEditor();
            clickOnStop(editor, "Synthetic Fort A", R.id.down);
            onMain(() -> editor.findViewById(R.id.saveButton).performClick());

            waitUntil(() -> editor.findViewById(R.id.saveError).getVisibility() == View.VISIBLE);
            assertEquals(editor.getString(R.string.edit_error_window_day, 2),
                    text(editor, R.id.saveError));
            assertTrue(editor.findViewById(R.id.saveButton).isEnabled());
        }
    }

    @Test
    public void edit_backWithChanges_asksBeforeDiscarding() {
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            ScheduleEditActivity editor = openEditor();
            clickOnStop(editor, "Synthetic Fort A", R.id.down);
            onMain(() -> editor.getOnBackPressedDispatcher().onBackPressed());

            waitUntil(() -> editor.getDialogForTesting() != null
                    && editor.getDialogForTesting().isShowing());
            assertFalse(editor.isFinishing());
            onMain(() -> editor.getDialogForTesting().getButton(AlertDialog.BUTTON_POSITIVE)
                    .performClick());
            waitUntil(editor::isFinishing);
            assertEquals(0, count("PUT", ITINERARY_PATH + "/schedule"));
        }
    }

    // ------------------------------------------------------------------ rename and delete

    @Test
    public void rename_patchesTheTitle() throws Exception {
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            ItineraryActivity screen = waitForContent(waitForActivity(ItineraryActivity.class));
            menu(screen, R.id.action_rename);
            waitUntil(() -> screen.getDialogForTesting() != null
                    && screen.getDialogForTesting().isShowing());
            onMain(() -> {
                AlertDialog dialog = screen.getDialogForTesting();
                ((EditText) dialog.findViewById(R.id.input)).setText("Renamed trip");
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });

            waitUntil(() -> "Renamed trip".contentEquals(
                    ((Toolbar) screen.findViewById(R.id.toolbar)).getTitle()));
            assertEquals("Renamed trip", new JSONObject(
                    lastRequest("PATCH", ITINERARY_PATH).getBody().utf8()).getString("title"));
        }
    }

    @Test
    public void delete_isConfirmedFirst() {
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            ItineraryActivity screen = waitForContent(waitForActivity(ItineraryActivity.class));
            menu(screen, R.id.action_delete);
            waitUntil(() -> screen.getDialogForTesting() != null
                    && screen.getDialogForTesting().isShowing());
            onMain(() -> screen.getDialogForTesting().getButton(AlertDialog.BUTTON_NEGATIVE)
                    .performClick());
            assertEquals(0, count("DELETE", ITINERARY_PATH));
            assertFalse(screen.isFinishing());

            menu(screen, R.id.action_delete);
            waitUntil(() -> screen.getDialogForTesting() != null
                    && screen.getDialogForTesting().isShowing());
            onMain(() -> screen.getDialogForTesting().getButton(AlertDialog.BUTTON_POSITIVE)
                    .performClick());
            waitUntil(screen::isFinishing);
            assertEquals(1, count("DELETE", ITINERARY_PATH));
        }
    }

    // ------------------------------------------------------------------ sessions

    @Test
    public void expiredAccessToken_isRefreshed_andTheItineraryShown() {
        expireOnce = true;
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            waitForContent(waitForActivity(ItineraryActivity.class));
            assertEquals(1, count("POST", "/api/v1/auth/refresh"));
            assertEquals("access-2", tokens.read().getAccessToken());
        }
    }

    @Test
    public void endedSession_opensLogin() {
        sessionRejected = true;
        grantLocalNetwork();
        try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
            waitForActivity(LoginActivity.class);
            assertEquals(null, tokens.read());
        }
    }

    // ------------------------------------------------------------------ dark theme, large text

    @Test
    public void darkThemeAndLargeText_keepEveryActionReachable() throws Exception {
        String fontScale = shell("settings get system font_scale").trim();
        String night = shell("cmd uimode night");
        try {
            shell("cmd uimode night yes");
            shell("settings put system font_scale 2.0");
            selection.add(1);
            try (ActivityScenario<ItineraryActivity> ignored = launchItinerary()) {
                ItineraryActivity screen = waitForContent(waitForActivity(ItineraryActivity.class));
                Configuration config = screen.getResources().getConfiguration();
                assertEquals(Configuration.UI_MODE_NIGHT_YES,
                        config.uiMode & Configuration.UI_MODE_NIGHT_MASK);
                assertEquals(2.0f, config.fontScale, 0.01f);
                RecyclerView list = screen.findViewById(R.id.list);
                for (int i = 0; i < list.getAdapter().getItemCount(); i++) {
                    row(list, i);
                    assertNoTouchProblems(screen);
                }
                ScheduleEditActivity editor = openEditor();
                assertNoTouchProblems(editor);
            }
            try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
                assertNoTouchProblems(readyForm());
            }
        } finally {
            shell("settings put system font_scale "
                    + (fontScale.isEmpty() || "null".equals(fontScale) ? "1.0" : fontScale));
            shell("cmd uimode night " + (night.contains("yes") ? "yes" : "no"));
        }
    }

    // ------------------------------------------------------------------ Phase 2 theme

    /**
     * With the system in light mode: the form, its date and time pickers, the Phase 1
     * completion screen, the rename dialog, the schedule editor with its snackbar and the saved
     * list are all dark, with readable text.
     */
    @Test
    public void theme_formPickersCompletionDialogsAndEditor_areDarkAndReadable_inSystemLightMode()
            throws Exception {
        ThemeChecks.inSystemMode("no", () -> {
            selection.add(1);
            selection.add(2);
            try (ActivityScenario<ItineraryFormActivity> ignored = launchForm()) {
                ItineraryFormActivity form = readyForm();
                ThemeChecks.assertDarkWindow(form);
                ThemeChecks.assertReadable(form);
                ThemeChecks.screenshot("itinerary_form", form);

                onMain(() -> form.findViewById(R.id.startDateButton).performClick());
                DialogFragment date = picker(form, "form_date_picker");
                ThemeChecks.assertReadable("date picker", date.requireDialog());
                ThemeChecks.screenshot("date_picker", date.requireDialog().getWindow()
                        .getDecorView());
                onMain(date::dismiss);

                onMain(() -> form.findViewById(R.id.dayStartButton).performClick());
                DialogFragment time = picker(form, "form_time_picker");
                ThemeChecks.assertReadable("time picker", time.requireDialog());
                ThemeChecks.screenshot("time_picker", time.requireDialog().getWindow()
                        .getDecorView());
                onMain(time::dismiss);

                onMain(() -> form.findViewById(R.id.generateButton).performClick());
                ItineraryActivity day = waitForContent(waitForActivity(ItineraryActivity.class));
                assertEquals(View.VISIBLE, day.findViewById(R.id.completionBar).getVisibility());
                ThemeChecks.assertDarkWindow(day);
                ThemeChecks.assertReadable(day);
                ThemeChecks.screenshot("itinerary_created", day);
                for (int i = 0; i < ((RecyclerView) day.findViewById(R.id.list)).getAdapter()
                        .getItemCount(); i++) {
                    row(day.findViewById(R.id.list), i);
                    ThemeChecks.assertReadable(day);
                }

                menu(day, R.id.action_rename);
                waitUntil(() -> day.getDialogForTesting() != null
                        && day.getDialogForTesting().isShowing());
                ThemeChecks.assertReadable("rename dialog", day.getDialogForTesting());
                ThemeChecks.screenshot("rename_dialog",
                        day.getDialogForTesting().getWindow().getDecorView());
                onMain(() -> day.getDialogForTesting().getButton(AlertDialog.BUTTON_NEGATIVE)
                        .performClick());

                ScheduleEditActivity editor = openEditor();
                ThemeChecks.assertDarkWindow(editor);
                ThemeChecks.assertReadable(editor);
                onMain(() -> editor.findViewById(R.id.saveButton).performClick());
                waitUntil(() -> {
                    View snack = editor.findViewById(
                            com.google.android.material.R.id.snackbar_text);
                    if (snack == null || !snack.isShown()) {
                        return false;
                    }
                    float alpha = 1f; // the snackbar fades in: wait until fully shown
                    for (View v = snack; v != null; v = v.getParent() instanceof View
                            ? (View) v.getParent() : null) {
                        alpha *= v.getAlpha();
                    }
                    return alpha >= 0.999f;
                });
                ThemeChecks.assertReadable(editor);
                ThemeChecks.screenshot("schedule_editor_snackbar", editor);
            }
            try (ActivityScenario<ItineraryListActivity> ignored = launchList()) {
                ItineraryListActivity list = waitForActivity(ItineraryListActivity.class);
                waitUntil(() -> ((RecyclerView) list.findViewById(R.id.list)).getChildCount() > 0);
                ThemeChecks.assertDarkWindow(list);
                ThemeChecks.assertReadable(list);
                ThemeChecks.screenshot("itinerary_list", list);
            }
        });
    }

    /** The picker shown by the form under {@code tag}, once its dialog is up. */
    @NonNull
    private static DialogFragment picker(@NonNull ItineraryFormActivity form, @NonNull String tag) {
        DialogFragment[] found = new DialogFragment[1];
        waitUntil(() -> { // evaluated on the main thread
            Object fragment = form.getSupportFragmentManager().findFragmentByTag(tag);
            found[0] = fragment instanceof DialogFragment
                    && ((DialogFragment) fragment).getDialog() != null
                    && ((DialogFragment) fragment).getDialog().isShowing()
                    ? (DialogFragment) fragment : null;
            return found[0] != null;
        });
        return found[0];
    }

    // ------------------------------------------------------------------ helpers

    private static Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private ActivityScenario<ItineraryActivity> launchItinerary() {
        return ActivityScenario.launch(ItineraryActivity.intent(context(), 41));
    }

    private ActivityScenario<ItineraryListActivity> launchList() {
        return ActivityScenario.launch(ItineraryListActivity.intent(context()));
    }

    private ActivityScenario<ItineraryFormActivity> launchForm() {
        return ActivityScenario.launch(ItineraryFormActivity.intent(context()));
    }

    /** The form with a start point set (the map picker is not driven here). */
    @NonNull
    private ItineraryFormActivity readyForm() {
        ItineraryFormActivity form = waitForActivity(ItineraryFormActivity.class);
        waitUntil(() -> form.findViewById(R.id.content).getVisibility() == View.VISIBLE);
        onMain(() -> {
            ((EditText) form.findViewById(R.id.startLabelInput)).setText("Synthetic base");
            formViewModel(form).edit(f -> f.setStartLocation(10.0, 76.3));
        });
        return form;
    }

    private static ItineraryFormViewModel formViewModel(@NonNull ItineraryFormActivity form) {
        return new ViewModelProvider(form).get(ItineraryFormViewModel.class);
    }

    @NonNull
    private static ItineraryActivity waitForContent(@NonNull ItineraryActivity screen) {
        waitUntil(() -> screen.findViewById(R.id.list).isShown()
                && ((RecyclerView) screen.findViewById(R.id.list)).getChildCount() > 0);
        return screen;
    }

    @NonNull
    private ScheduleEditActivity openEditor() {
        ItineraryActivity screen = waitForContent(waitForActivity(ItineraryActivity.class));
        menu(screen, R.id.action_edit);
        ScheduleEditActivity editor = waitForActivity(ScheduleEditActivity.class);
        waitUntil(() -> editor.findViewById(R.id.saveBar).isShown());
        return editor;
    }

    private static void menu(@NonNull Activity screen, int item) {
        onMain(() -> ((Toolbar) screen.findViewById(R.id.toolbar)).getMenu()
                .performIdentifierAction(item, 0));
    }

    /** Clicks one action chip on the editor row of {@code name}. */
    private static void clickOnStop(@NonNull ScheduleEditActivity editor, @NonNull String name,
                                    int action) {
        RecyclerView list = editor.findViewById(R.id.list);
        for (int i = 0; i < list.getAdapter().getItemCount(); i++) {
            View row = row(list, i);
            TextView title = row.findViewById(R.id.name);
            if (title != null && name.contentEquals(title.getText())) {
                onMain(() -> row.findViewById(action).performClick());
                waitUntil(() -> editor.findViewById(R.id.saveButton).isEnabled());
                return;
            }
        }
        fail("no editor row for " + name);
    }

    /** The laid-out view of adapter position {@code position}, scrolling to it first. */
    @NonNull
    private static View row(@NonNull RecyclerView list, int position) {
        View[] found = new View[1];
        onMain(() -> list.scrollToPosition(position));
        waitUntil(() -> {
            RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
            found[0] = holder == null ? null : holder.itemView;
            return found[0] != null;
        });
        return found[0];
    }

    /**
     * Every visible, enabled, clickable view is at least 48 dp tall and has a label (its text, a
     * content description or labelled children) for TalkBack.
     */
    private static void assertNoTouchProblems(@NonNull Activity activity) {
        List<String> problems = new ArrayList<>();
        onMain(() -> collectTouchProblems(activity.getWindow().getDecorView(),
                activity.getResources().getDisplayMetrics().density, problems));
        assertTrue(activity.getClass().getSimpleName() + ": " + problems, problems.isEmpty());
    }

    private static void collectTouchProblems(@NonNull View view, float density,
                                             @NonNull List<String> problems) {
        if (!view.isShown()) {
            return;
        }
        if (view.isClickable() && view.isEnabled() && !(view instanceof RecyclerView)
                && view.getWidth() > 0) {
            String name = idName(view);
            if (view.getHeight() < Math.round(48 * density) - 1) {
                problems.add(name + " is " + view.getHeight() + " px tall");
            }
            if (!hasLabel(view)) {
                problems.add(name + " has no label");
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectTouchProblems(group.getChildAt(i), density, problems);
            }
        }
    }

    @NonNull
    private static String idName(@NonNull View view) {
        try {
            return view.getId() == View.NO_ID ? view.getClass().getSimpleName()
                    : view.getResources().getResourceEntryName(view.getId());
        } catch (android.content.res.Resources.NotFoundException e) {
            return view.getClass().getSimpleName();
        }
    }

    private static boolean hasLabel(@NonNull View view) {
        if (view.getContentDescription() != null && view.getContentDescription().length() > 0) {
            return true;
        }
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            // An empty text field is labelled by its hint (TextInputEditText returns the
            // TextInputLayout's hint, which TalkBack reads).
            CharSequence hint = ((TextView) view).getHint();
            return (text != null && text.length() > 0) || (hint != null && hint.length() > 0);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (group.getChildAt(i).isShown() && hasLabel(group.getChildAt(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void grantLocalNetwork() {
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(
                    context().getPackageName(), "android.permission.ACCESS_LOCAL_NETWORK");
        }
    }

    @NonNull
    private static String shell(@NonNull String command) throws IOException {
        ParcelFileDescriptor fd = InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .executeShellCommand(command);
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int n;
            while ((n = in.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @NonNull
    private static String text(@NonNull Activity activity, int id) {
        return text(activity.getWindow().getDecorView(), id);
    }

    @NonNull
    private static String text(@NonNull View root, int id) {
        TextView view = root.findViewById(id);
        assertNotNull(root.getResources().getResourceEntryName(id), view);
        return view.getText() == null ? "" : view.getText().toString();
    }

    private int count(@NonNull String method, @NonNull String path) {
        int n = 0;
        for (RecordedRequest request : requests) {
            if (method.equals(request.getMethod()) && path.equals(request.getUrl().encodedPath())) {
                n++;
            }
        }
        return n;
    }

    @NonNull
    private RecordedRequest lastRequest(@NonNull String method, @NonNull String path) {
        RecordedRequest last = null;
        for (RecordedRequest request : requests) {
            if (method.equals(request.getMethod()) && path.equals(request.getUrl().encodedPath())) {
                last = request;
            }
        }
        assertNotNull(method + " " + path, last);
        return last;
    }

    @SuppressWarnings("unchecked")
    @NonNull
    private static <T extends Activity> T waitForActivity(@NonNull Class<T> type) {
        Object[] found = new Object[1];
        waitUntil(() -> {
            Collection<Activity> resumed = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED);
            found[0] = null;
            for (Activity activity : resumed) {
                if (type.isInstance(activity)) {
                    found[0] = activity;
                }
            }
            return found[0] != null;
        });
        return (T) found[0];
    }

    /** A resumed {@code type} other than {@code previous}, e.g. after a configuration change. */
    @SuppressWarnings("unchecked")
    @NonNull
    private static <T extends Activity> T waitForNewActivity(@NonNull Class<T> type,
                                                             @NonNull T previous) {
        Object[] found = new Object[1];
        waitUntil(() -> {
            found[0] = null;
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)) {
                if (type.isInstance(activity) && activity != previous) {
                    found[0] = activity;
                }
            }
            return found[0] != null;
        });
        return (T) found[0];
    }

    private static void assertNoResumed(@NonNull Class<? extends Activity> type) {
        onMain(() -> {
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)) {
                assertFalse(type.getSimpleName() + " is open", type.isInstance(activity));
            }
        });
    }

    /** Clicks the toolbar's Up button, found by its content description. */
    private static void clickUp(@NonNull Activity screen) {
        onMain(() -> {
            ArrayList<View> found = new ArrayList<>();
            screen.findViewById(R.id.toolbar).findViewsWithText(found,
                    screen.getString(R.string.navigate_up),
                    View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            assertEquals(1, found.size());
            found.get(0).performClick();
        });
    }

    /** Requests that change something on the server (anything but GET). */
    private int writes() {
        int writes = 0;
        for (RecordedRequest request : requests) {
            if (!"GET".equals(request.getMethod())) {
                writes++;
            }
        }
        return writes;
    }

    /** Polls {@code condition} on the main thread until it holds. */
    private static void waitUntil(@NonNull BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            boolean[] met = new boolean[1];
            onMain(() -> met[0] = condition.getAsBoolean());
            if (met[0]) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        fail("condition not met within " + TIMEOUT_MS + " ms");
    }

    private static void onMain(@NonNull Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    private static MockResponse json(int code, String body) {
        return new MockResponse.Builder()
                .code(code)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    private static MockResponse error(int code, String errorCode) {
        return json(code, "{\"error\":{\"code\":\"" + errorCode + "\",\"message\":\"m\","
                + "\"details\":[],\"request_id\":\"r\"}}");
    }

    private static final class MemoryTokenStore implements TokenStore {
        @Nullable
        private StoredTokens stored;

        @Nullable
        @Override
        public synchronized StoredTokens read() {
            return stored;
        }

        @Override
        public synchronized void save(@NonNull StoredTokens tokens) {
            stored = tokens;
        }

        @Override
        public synchronized void clear() {
            stored = null;
        }
    }
}
