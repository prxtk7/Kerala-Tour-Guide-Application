package com.keralaexplorer.app.ui.preferences;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.network.LoopbackSocketFactoryAccess;
import com.keralaexplorer.app.data.selection.SelectionStorage;
import com.keralaexplorer.app.data.selection.SelectionStore;
import com.keralaexplorer.app.data.selection.SharedPreferencesSelectionStorage;
import com.keralaexplorer.app.data.model.UserResponse;
import com.keralaexplorer.app.data.result.ApiResult;
import com.keralaexplorer.app.ui.account.AccountActivity;
import com.keralaexplorer.app.ui.auth.LoginActivity;
import com.keralaexplorer.app.ui.catalogue.DestinationDetailActivity;
import com.keralaexplorer.app.ui.catalogue.DestinationListActivity;
import com.keralaexplorer.app.ui.map.DestinationMapActivity;
import com.keralaexplorer.app.ui.map.DestinationMapViewModel;
import com.keralaexplorer.app.ui.selection.SelectionActivity;
import com.keralaexplorer.app.ui.theme.ThemeChecks;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.HttpUrl;

/**
 * Remaining Phase 4 work on the device, against MockWebServer: the preferences questionnaire and
 * settings (FR-010, FR-011), "For you" (FR-024) and the trip selection (FR-040), including the
 * selection being emptied at session boundaries on a shared device. Every category, destination
 * and account here is a synthetic placeholder, not catalogue or user data (Q-19).
 */
@RunWith(AndroidJUnit4.class)
public class PreferencesSelectionInstrumentedTest {

    private static final long TIMEOUT_MS = 15_000;

    private static final String CATEGORIES = "[{\"code\":\"SYNTHETIC_A\",\"name\":\"Synthetic A\","
            + "\"default_visit_minutes\":60,\"display_order\":1},{\"code\":\"SYNTHETIC_B\","
            + "\"name\":\"Synthetic B\",\"default_visit_minutes\":60,\"display_order\":2}]";
    private static final String DEFAULT_PREFERENCES = "{\"preferred_category_codes\":[],"
            + "\"pace\":\"MODERATE\",\"default_day_start_time\":\"09:00\","
            + "\"default_day_end_time\":\"18:00\",\"questionnaire_completed\":false}";
    private static final String PREFERRED_A_B = "{\"preferred_category_codes\":"
            + "[\"SYNTHETIC_A\",\"SYNTHETIC_B\"],\"pace\":\"RELAXED\","
            + "\"default_day_start_time\":\"08:30\",\"default_day_end_time\":\"18:30\","
            + "\"questionnaire_completed\":true}";

    private static String item(int id, String name) {
        return "{\"id\":" + id + ",\"slug\":\"synthetic-" + id + "\",\"name\":\"" + name + "\","
                + "\"short_description\":null,\"district\":null,\"primary_category\":null,"
                + "\"category_codes\":[],\"latitude\":9.5,\"longitude\":76.5,\"visit_minutes\":null,"
                + "\"visit_duration_basis\":null,\"opening_hours_status\":\"UNKNOWN\","
                + "\"image_url\":null,\"image_alt_text\":null,\"is_active\":true}";
    }

    private static final String PAGE = "{\"items\":[" + item(1, "Synthetic Place A") + ","
            + item(2, "Synthetic Place B") + "],\"page\":1,\"page_size\":20,\"total_items\":2,"
            + "\"total_pages\":1}";
    private static final String DETAIL_1 = item(1, "Synthetic Place A").replace(
            "\"is_active\":true}", "\"is_active\":true,\"description\":null,\"location_text\":null,"
                    + "\"categories\":[],\"opening_hours\":[],\"closed_days_of_week\":null,"
                    + "\"opening_hours_warning\":\"HOURS_UNKNOWN\",\"entry_fee\":{\"status\":"
                    + "\"UNKNOWN\",\"domestic_adult_inr\":null,\"foreign_adult_inr\":null},"
                    + "\"website_url\":null,\"notes\":null,\"image\":null,\"source\":{\"name\":"
                    + "\"Synthetic source\",\"url\":null,\"retrieved_on\":null},"
                    + "\"last_verified_on\":null}");
    private static final String MARKERS = "{\"items\":[{\"id\":1,\"name\":\"Synthetic Place A\","
            + "\"latitude\":9.5,\"longitude\":76.5,\"primary_category_code\":null}]}";

    /** Synthetic second account for the account-switch check. */
    private static final String LOGIN_B = "{\"user\":{\"id\":18,\"email\":"
            + "\"second.traveller@example.com\",\"display_name\":\"Synthetic User B\","
            + "\"questionnaire_completed\":false,\"created_at\":\"2027-01-02T10:00:00Z\"},"
            + "\"tokens\":{\"access_token\":\"access-b\",\"token_type\":\"bearer\","
            + "\"expires_in\":1800,\"refresh_token\":\"refresh-b\","
            + "\"refresh_expires_in\":2592000}}";

    private volatile String categories = CATEGORIES;
    private volatile String preferences = DEFAULT_PREFERENCES;
    private volatile int failPreferencesGets;
    private volatile int failPreferencesPuts;
    /** Preferences answer 401 and the refresh token is rejected: the session has ended. */
    private volatile boolean sessionRejected;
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
                String path = request.getUrl().encodedPath();
                switch (path) {
                    case "/api/v1/districts":
                        return json(200, "[{\"code\":\"IDUKKI\",\"name\":\"Idukki\"}]");
                    case "/api/v1/categories":
                        return json(200, categories);
                    case "/api/v1/users/me/preferences":
                        if (sessionRejected) {
                            return json(401, "{\"error\":{\"code\":\"TOKEN_EXPIRED\","
                                    + "\"message\":\"m\",\"request_id\":\"r\"}}");
                        }
                        if ("PUT".equals(request.getMethod())) {
                            if (failPreferencesPuts > 0) {
                                failPreferencesPuts--;
                                return json(503, "{\"error\":{\"code\":\"SERVICE_UNAVAILABLE\","
                                        + "\"message\":\"m\",\"request_id\":\"r\"}}");
                            }
                            return json(200, PREFERRED_A_B);
                        }
                        if (failPreferencesGets > 0) {
                            failPreferencesGets--;
                            return json(503, "{\"error\":{\"code\":\"SERVICE_UNAVAILABLE\","
                                    + "\"message\":\"m\",\"request_id\":\"r\"}}");
                        }
                        return json(200, preferences);
                    case "/api/v1/users/me":
                        return json(200, "{\"id\":17,\"email\":\"traveller@example.com\","
                                + "\"display_name\":\"Synthetic User\","
                                + "\"questionnaire_completed\":true,"
                                + "\"created_at\":\"2027-01-02T10:00:00Z\"}");
                    case "/api/v1/auth/refresh":
                        return json(401, "{\"error\":{\"code\":\"REFRESH_TOKEN_INVALID\","
                                + "\"message\":\"m\",\"request_id\":\"r\"}}");
                    case "/api/v1/auth/login":
                        return json(200, LOGIN_B);
                    case "/api/v1/auth/logout":
                        return new MockResponse.Builder().code(204).build();
                    case "/api/v1/destinations":
                        return json(200, PAGE);
                    case "/api/v1/destinations/markers":
                        return json(200, MARKERS);
                    case "/api/v1/destinations/1":
                        return json(200, DETAIL_1);
                    default:
                        return json(404, "{\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"m\","
                                + "\"request_id\":\"r\"}}");
                }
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
        AppContainer.replaceForTesting(original);
        server.close();
    }

    // ------------------------------------------------------------------ questionnaire (FR-010)

    @Test
    public void questionnaire_savesAnswers_marksItCompleted_andOpensTheList() throws Exception {
        try (ActivityScenario<PreferencesActivity> ignored = launchQuestionnaire()) {
            PreferencesActivity screen = waitForActivity(PreferencesActivity.class);
            waitUntil(() -> chips(screen).getChildCount() == 2);
            assertEquals(View.VISIBLE, screen.findViewById(R.id.skipButton).getVisibility());
            assertTrue(((CompoundButton) screen.findViewById(R.id.paceModerate)).isChecked());

            onMain(() -> {
                ((Chip) chips(screen).getChildAt(1)).setChecked(true);
                screen.findViewById(R.id.paceRelaxed).performClick();
                screen.findViewById(R.id.saveButton).performClick();
            });

            waitForActivity(DestinationListActivity.class);
            // Field order is up to Gson on the device; compare the values.
            JSONObject put = new JSONObject(
                    lastRequest("PUT", "/api/v1/users/me/preferences").getBody().utf8());
            assertEquals(5, put.length());
            assertEquals("[\"SYNTHETIC_B\"]", put.getJSONArray("preferred_category_codes").toString());
            assertEquals("RELAXED", put.getString("pace"));
            assertEquals("09:00", put.getString("default_day_start_time"));
            assertEquals("18:00", put.getString("default_day_end_time"));
            assertTrue(put.getBoolean("mark_questionnaire_completed"));
        }
    }

    @Test
    public void questionnaire_skip_sendsNothing_andOpensTheList() {
        try (ActivityScenario<PreferencesActivity> ignored = launchQuestionnaire()) {
            PreferencesActivity screen = waitForActivity(PreferencesActivity.class);
            waitUntil(() -> chips(screen).getChildCount() == 2);
            onMain(() -> screen.findViewById(R.id.skipButton).performClick());

            waitForActivity(DestinationListActivity.class);
            assertEquals(0, count("PUT", "/api/v1/users/me/preferences"));
        }
    }

    @Test
    public void questionnaire_withoutCategories_stillSavesPaceAndTimes() throws Exception {
        categories = "[]"; // empty catalogue until Q-19
        try (ActivityScenario<PreferencesActivity> ignored = launchQuestionnaire()) {
            PreferencesActivity screen = waitForActivity(PreferencesActivity.class);
            waitUntil(() -> screen.findViewById(R.id.content).getVisibility() == View.VISIBLE);
            assertEquals(screen.getString(R.string.preferences_categories_empty),
                    text(screen, R.id.categoriesHelper));
            assertEquals(View.GONE, chips(screen).getVisibility());

            onMain(() -> {
                screen.findViewById(R.id.pacePacked).performClick();
                screen.findViewById(R.id.saveButton).performClick();
            });
            waitForActivity(DestinationListActivity.class);
            JSONObject put = new JSONObject(
                    lastRequest("PUT", "/api/v1/users/me/preferences").getBody().utf8());
            assertEquals(0, put.getJSONArray("preferred_category_codes").length());
            assertEquals("PACKED", put.getString("pace"));
        }
    }

    @Test
    public void loadFailure_showsRetry_andRetryRecovers() {
        failPreferencesGets = 1;
        try (ActivityScenario<PreferencesActivity> ignored = launchSettings()) {
            PreferencesActivity screen = waitForActivity(PreferencesActivity.class);
            waitUntil(() -> text(screen, R.id.stateTitle)
                    .equals(screen.getString(R.string.preferences_load_failed)));
            assertEquals(screen.getString(R.string.error_service_unavailable),
                    text(screen, R.id.stateMessage));
            assertEquals(View.GONE, screen.findViewById(R.id.content).getVisibility());

            onMain(() -> screen.findViewById(R.id.retryButton).performClick());
            waitUntil(() -> screen.findViewById(R.id.content).getVisibility() == View.VISIBLE
                    && chips(screen).getChildCount() == 2);
        }
    }

    @Test
    public void saveFailure_keepsTheAnswers_andSavingAgainSucceeds() throws Exception {
        failPreferencesPuts = 1;
        try (ActivityScenario<PreferencesActivity> ignored = launchQuestionnaire()) {
            PreferencesActivity screen = waitForActivity(PreferencesActivity.class);
            waitUntil(() -> chips(screen).getChildCount() == 2);
            onMain(() -> {
                ((Chip) chips(screen).getChildAt(1)).setChecked(true);
                screen.findViewById(R.id.paceRelaxed).performClick();
                screen.findViewById(R.id.saveButton).performClick();
            });

            waitUntil(() -> screen.findViewById(R.id.errorText).getVisibility() == View.VISIBLE);
            assertEquals(screen.getString(R.string.error_service_unavailable),
                    text(screen, R.id.errorText));
            assertTrue(((Chip) chips(screen).getChildAt(1)).isChecked());
            assertTrue(((CompoundButton) screen.findViewById(R.id.paceRelaxed)).isChecked());
            assertTrue(screen.findViewById(R.id.saveButton).isEnabled());

            onMain(() -> screen.findViewById(R.id.saveButton).performClick());
            waitForActivity(DestinationListActivity.class);
            assertEquals(2, count("PUT", "/api/v1/users/me/preferences"));
            JSONObject put = new JSONObject(
                    lastRequest("PUT", "/api/v1/users/me/preferences").getBody().utf8());
            assertEquals("[\"SYNTHETIC_B\"]", put.getJSONArray("preferred_category_codes").toString());
            assertEquals("RELAXED", put.getString("pace"));
        }
    }

    @Test
    public void invalidDailyWindow_isShown_andNotSent() {
        try (ActivityScenario<PreferencesActivity> ignored = launchSettings()) {
            PreferencesActivity screen = waitForActivity(PreferencesActivity.class);
            waitUntil(() -> chips(screen).getChildCount() == 2);
            onMain(() -> {
                PreferencesViewModel vm = new ViewModelProvider(screen).get(PreferencesViewModel.class);
                vm.setEndMinutes(10 * 60); // 09:00–10:00: shorter than 2 hours
                screen.findViewById(R.id.saveButton).performClick();
            });
            waitUntil(() -> screen.findViewById(R.id.windowError).getVisibility() == View.VISIBLE);
            assertEquals(screen.getString(R.string.preferences_window_too_short),
                    text(screen, R.id.windowError));
            assertEquals(0, count("PUT", "/api/v1/users/me/preferences"));
        }
    }

    @Test
    public void settings_showTheStoredAnswers_withoutSkip() {
        preferences = PREFERRED_A_B;
        try (ActivityScenario<PreferencesActivity> ignored = launchSettings()) {
            PreferencesActivity screen = waitForActivity(PreferencesActivity.class);
            waitUntil(() -> chips(screen).getChildCount() == 2);
            assertEquals(View.GONE, screen.findViewById(R.id.skipButton).getVisibility());
            assertTrue(((Chip) chips(screen).getChildAt(0)).isChecked());
            assertTrue(((Chip) chips(screen).getChildAt(1)).isChecked());
            assertTrue(((CompoundButton) screen.findViewById(R.id.paceRelaxed)).isChecked());
        }
    }

    // ------------------------------------------------------------------ "For you" (FR-024)

    @Test
    public void forYou_appliesThePreferredCategories() {
        preferences = PREFERRED_A_B;
        try (ActivityScenario<DestinationListActivity> ignored = launchList(false)) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);
            assertEquals(View.VISIBLE, list.findViewById(R.id.forYouGroup).getVisibility());

            onMain(() -> list.findViewById(R.id.forYouChip).performClick());
            waitUntil(() -> {
                RecordedRequest last = lastRequestOrNull("GET", "/api/v1/destinations");
                return last != null && Arrays.asList("SYNTHETIC_A", "SYNTHETIC_B")
                        .equals(last.getUrl().queryParameterValues("category"));
            });
            assertFalse(list.findViewById(R.id.categoryLayout).isEnabled());

            onMain(() -> list.findViewById(R.id.forYouChip).performClick());
            waitUntil(() -> lastRequestOrNull("GET", "/api/v1/destinations").getUrl()
                    .queryParameterValues("category").isEmpty());
        }
    }

    @Test
    public void forYou_withoutPreferredCategories_explainsAndOffersSettings() {
        try (ActivityScenario<DestinationListActivity> ignored = launchList(false)) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);
            int before = count("GET", "/api/v1/destinations");

            onMain(() -> list.findViewById(R.id.forYouChip).performClick());
            waitUntil(() -> list.findViewById(R.id.forYouMessage).getVisibility() == View.VISIBLE);
            assertEquals(list.getString(R.string.for_you_no_categories),
                    text(list, R.id.forYouMessage));
            assertFalse(((Chip) list.findViewById(R.id.forYouChip)).isChecked());
            assertEquals(before, count("GET", "/api/v1/destinations"));

            onMain(() -> list.findViewById(R.id.forYouAction).performClick());
            waitForActivity(PreferencesActivity.class);
        }
    }

    @Test
    public void forYou_afterTheSessionEnded_offersLogIn_andEmptiesTheSelection() {
        sessionRejected = true;
        selection.add(1);
        grantLocalNetwork();
        try (ActivityScenario<DestinationListActivity> ignored = launchList(false)) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);

            onMain(() -> list.findViewById(R.id.forYouChip).performClick());
            waitUntil(() -> list.findViewById(R.id.forYouAction).getVisibility() == View.VISIBLE);
            assertEquals(list.getString(R.string.for_you_failed) + " "
                    + list.getString(R.string.error_session_expired), text(list, R.id.forYouMessage));
            assertEquals(list.getString(R.string.for_you_log_in), text(list, R.id.forYouAction));
            assertFalse(((Chip) list.findViewById(R.id.forYouChip)).isChecked());
            // The refresh token was rejected: the session ended, and with it the selection.
            assertNull(tokens.read());
            assertTrue(selection.getIds().isEmpty());
            assertEquals(1, count("POST", "/api/v1/auth/refresh"));

            onMain(() -> list.findViewById(R.id.forYouAction).performClick());
            waitForActivity(LoginActivity.class);
        }
    }

    @Test
    public void guests_haveNoForYou() {
        tokens.clear();
        try (ActivityScenario<DestinationListActivity> ignored = launchList(true)) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);
            assertEquals(View.GONE, list.findViewById(R.id.forYouGroup).getVisibility());
        }
    }

    // ------------------------------------------------------------------ selection (FR-040)

    @Test
    public void selection_fromTheList_isShownOnTheSelectionScreen_andCanBeRemoved() {
        tokens.clear(); // guests can select too
        try (ActivityScenario<DestinationListActivity> ignored = launchList(true)) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);
            onMain(() -> rowCheck(list, 0).performClick());
            assertTrue(selection.contains(1));
            assertEquals(list.getString(R.string.selection_menu, 1), String.valueOf(
                    ((com.google.android.material.appbar.MaterialToolbar) list.findViewById(
                            R.id.toolbar)).getMenu().findItem(R.id.action_selection).getTitle()));

            onMain(() -> ((com.google.android.material.appbar.MaterialToolbar) list.findViewById(
                    R.id.toolbar)).getMenu().performIdentifierAction(R.id.action_selection, 0));
            SelectionActivity screen = waitForActivity(SelectionActivity.class);
            waitUntil(() -> selectionRows(screen) == 1);
            RecyclerView rows = screen.findViewById(R.id.list);
            assertEquals("Synthetic Place A",
                    ((TextView) rows.getChildAt(0).findViewById(R.id.name)).getText().toString());

            onMain(() -> rows.getChildAt(0).findViewById(R.id.removeButton).performClick());
            waitUntil(() -> text(screen, R.id.stateTitle)
                    .equals(screen.getString(R.string.selection_empty_title)));
            assertFalse(selection.contains(1));
        }
    }

    @Test
    public void fullSelection_refusesThe21st_andLeavesItUnchecked() {
        for (long id = 101; id < 121; id++) {
            selection.add(id);
        }
        try (ActivityScenario<DestinationListActivity> ignored = launchList(true)) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);
            onMain(() -> rowCheck(list, 0).performClick());
            waitUntil(() -> !rowCheck(list, 0).isChecked());
            assertFalse(selection.contains(1));
            assertEquals(20, selection.size());
        }
    }

    /** Phase 2: questionnaire and selection stay dark and readable with the system light. */
    @Test
    public void theme_questionnaireAndSelection_areDarkAndReadable_inSystemLightMode()
            throws Exception {
        ThemeChecks.inSystemMode("no", () -> {
            try (ActivityScenario<PreferencesActivity> ignored = launchQuestionnaire()) {
                PreferencesActivity screen = waitForActivity(PreferencesActivity.class);
                waitUntil(() -> chips(screen).getChildCount() == 2);
                // One chip checked and one not: both states must be readable.
                onMain(() -> ((Chip) chips(screen).getChildAt(1)).setChecked(true));
                ThemeChecks.assertDarkWindow(screen);
                ThemeChecks.assertReadable(screen);
                ThemeChecks.screenshot("preferences", screen);
            }
            selection.add(1);
            selection.add(99); // not among the active markers: the "no longer listed" note
            try (ActivityScenario<SelectionActivity> ignored = ActivityScenario.launch(
                    SelectionActivity.intent(InstrumentationRegistry.getInstrumentation()
                            .getTargetContext()))) {
                SelectionActivity screen = waitForActivity(SelectionActivity.class);
                waitUntil(() -> selectionRows(screen) == 2);
                ThemeChecks.assertDarkWindow(screen);
                ThemeChecks.assertReadable(screen);
                ThemeChecks.screenshot("selection", screen);
            }
        });
    }

    @Test
    public void selectionScreen_marksDestinationsNoLongerListed() {
        selection.add(1);
        selection.add(99); // not among the active markers
        try (ActivityScenario<SelectionActivity> ignored = ActivityScenario.launch(
                SelectionActivity.intent(InstrumentationRegistry.getInstrumentation()
                        .getTargetContext()))) {
            SelectionActivity screen = waitForActivity(SelectionActivity.class);
            waitUntil(() -> selectionRows(screen) == 2);
            RecyclerView rows = screen.findViewById(R.id.list);
            assertEquals(View.VISIBLE,
                    rows.getChildAt(1).findViewById(R.id.note).getVisibility());
            assertEquals(screen.getString(R.string.selection_count, 2),
                    String.valueOf(((com.google.android.material.appbar.MaterialToolbar)
                            screen.findViewById(R.id.toolbar)).getSubtitle()));
        }
    }

    @Test
    public void detailsButton_addsAndRemoves() {
        Intent intent = DestinationDetailActivity.intent(
                InstrumentationRegistry.getInstrumentation().getTargetContext(), 1, null);
        try (ActivityScenario<DestinationDetailActivity> ignored = ActivityScenario.launch(intent)) {
            DestinationDetailActivity screen = waitForActivity(DestinationDetailActivity.class);
            waitUntil(() -> screen.findViewById(R.id.selectionButton).getVisibility() == View.VISIBLE);
            assertEquals(screen.getString(R.string.selection_add), text(screen, R.id.selectionButton));

            onMain(() -> screen.findViewById(R.id.selectionButton).performClick());
            assertTrue(selection.contains(1));
            assertEquals(screen.getString(R.string.selection_remove),
                    text(screen, R.id.selectionButton));

            onMain(() -> screen.findViewById(R.id.selectionButton).performClick());
            assertFalse(selection.contains(1));
        }
    }

    @Test
    public void mapCardButton_addsAndRemoves() {
        tokens.clear();
        try (ActivityScenario<DestinationMapActivity> ignored = ActivityScenario.launch(
                DestinationMapActivity.intent(InstrumentationRegistry.getInstrumentation()
                        .getTargetContext(), true))) {
            DestinationMapActivity map = waitForActivity(DestinationMapActivity.class);
            waitUntil(() -> count("GET", "/api/v1/destinations/markers") > 0);
            // Selecting the marker directly; tapping rendered markers is covered by the M4 tests.
            waitUntil(() -> {
                new ViewModelProvider(map).get(DestinationMapViewModel.class).select(1L);
                return map.findViewById(R.id.markerCard).getVisibility() == View.VISIBLE;
            });
            assertEquals("Synthetic Place A", text(map, R.id.markerName));
            assertEquals(map.getString(R.string.selection_add),
                    text(map, R.id.markerSelectionButton));

            onMain(() -> map.findViewById(R.id.markerSelectionButton).performClick());
            assertTrue(selection.contains(1));
            assertEquals(map.getString(R.string.selection_remove),
                    text(map, R.id.markerSelectionButton));

            onMain(() -> map.findViewById(R.id.markerSelectionButton).performClick());
            assertFalse(selection.contains(1));
            assertEquals(map.getString(R.string.selection_add),
                    text(map, R.id.markerSelectionButton));
        }
    }

    @Test
    public void logout_emptiesTheSelection() {
        selection.add(1);
        selection.add(2);
        grantLocalNetwork();
        try (ActivityScenario<AccountActivity> ignored = ActivityScenario.launch(
                AccountActivity.class)) {
            AccountActivity account = waitForActivity(AccountActivity.class);
            waitUntil(() -> account.findViewById(R.id.userGroup).getVisibility() == View.VISIBLE);
            onMain(() -> account.findViewById(R.id.logoutButton).performClick());

            waitForActivity(LoginActivity.class);
            assertNull(tokens.read());
            assertTrue(selection.getIds().isEmpty());
        }
    }

    @Test
    public void accountSwitch_secondUserStartsWithAnEmptySelection() throws Exception {
        // User A is signed in with a selection; user B signs in on the same device.
        selection.add(1);
        selection.add(2);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ApiResult<UserResponse>> result = new AtomicReference<>();
        AppContainer.get().getAuthRepository().login("second.traveller@example.com",
                "a-long-passphrase", value -> {
                    result.set(value);
                    done.countDown();
                });
        assertTrue(done.await(TIMEOUT_MS, TimeUnit.MILLISECONDS));

        assertTrue(result.get().isSuccess());
        assertEquals("access-b", tokens.read().getAccessToken());
        assertTrue(selection.getIds().isEmpty());

        // User B's own selection then works as usual.
        assertEquals(SelectionStore.AddResult.ADDED, selection.add(2));
        assertEquals(java.util.Collections.singletonList(2L), selection.getIds());
    }

    @Test
    public void guestSelection_staysThroughoutGuestBrowsing() {
        tokens.clear();
        selection.add(2);
        try (ActivityScenario<DestinationListActivity> ignored = launchList(true)) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);
            onMain(() -> rowCheck(list, 0).performClick());
            assertEquals(Arrays.asList(2L, 1L), selection.getIds());
            assertTrue(rowCheck(list, 1).isChecked());
        }
    }

    @Test
    public void storedSelection_survivesANewStore() {
        android.content.Context context =
                InstrumentationRegistry.getInstrumentation().getTargetContext();
        SelectionStore first = new SelectionStore(new SharedPreferencesSelectionStorage(context));
        for (Long id : first.getIds()) {
            first.remove(id);
        }
        first.add(5);
        first.add(3);

        SelectionStore restarted =
                new SelectionStore(new SharedPreferencesSelectionStorage(context));

        assertEquals(Arrays.asList(5L, 3L), restarted.getIds());
        restarted.remove(5);
        restarted.remove(3);
    }

    // ------------------------------------------------------------------ helpers

    private ActivityScenario<PreferencesActivity> launchQuestionnaire() {
        return ActivityScenario.launch(PreferencesActivity.questionnaire(
                InstrumentationRegistry.getInstrumentation().getTargetContext()));
    }

    private ActivityScenario<PreferencesActivity> launchSettings() {
        return ActivityScenario.launch(PreferencesActivity.settings(
                InstrumentationRegistry.getInstrumentation().getTargetContext()));
    }

    private ActivityScenario<DestinationListActivity> launchList(boolean guest) {
        return ActivityScenario.launch(DestinationListActivity.intent(
                InstrumentationRegistry.getInstrumentation().getTargetContext(), guest));
    }

    /** The login screen asks for local network access on API 37; grant it so it stays resumed. */
    private static void grantLocalNetwork() {
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(
                    InstrumentationRegistry.getInstrumentation().getTargetContext().getPackageName(),
                    "android.permission.ACCESS_LOCAL_NETWORK");
        }
    }

    private static ChipGroup chips(@NonNull Activity activity) {
        return activity.findViewById(R.id.categoryChips);
    }

    private static CompoundButton rowCheck(@NonNull DestinationListActivity list, int position) {
        RecyclerView rows = list.findViewById(R.id.list);
        RecyclerView.ViewHolder holder = rows.findViewHolderForAdapterPosition(position);
        assertNotNull(holder);
        return holder.itemView.findViewById(R.id.selectCheck);
    }

    private static int itemCount(@NonNull DestinationListActivity list) {
        RecyclerView rows = list.findViewById(R.id.list);
        // Destination rows laid out (the footer adapter adds no row without more pages).
        return rows.getVisibility() == View.VISIBLE ? rows.getChildCount() : 0;
    }

    private static int selectionRows(@NonNull SelectionActivity screen) {
        RecyclerView rows = screen.findViewById(R.id.list);
        return rows.getVisibility() == View.VISIBLE ? rows.getChildCount() : 0;
    }

    @NonNull
    private static String text(@NonNull Activity activity, int id) {
        TextView view = activity.findViewById(id);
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

    @Nullable
    private RecordedRequest lastRequestOrNull(@NonNull String method, @NonNull String path) {
        RecordedRequest last = null;
        for (RecordedRequest request : requests) {
            if (method.equals(request.getMethod()) && path.equals(request.getUrl().encodedPath())) {
                last = request;
            }
        }
        return last;
    }

    @NonNull
    private RecordedRequest lastRequest(@NonNull String method, @NonNull String path) {
        RecordedRequest last = lastRequestOrNull(method, path);
        assertNotNull(method + " " + path, last);
        return last;
    }

    @SuppressWarnings("unchecked")
    @NonNull
    private static <T extends Activity> T waitForActivity(@NonNull Class<T> type) {
        Object[] found = new Object[1];
        // Conditions run on the main thread (see waitUntil).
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
