package com.keralaexplorer.app.ui.catalogue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.MenuItem;
import android.widget.AutoCompleteTextView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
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
import com.google.android.material.textfield.TextInputLayout;
import com.keralaexplorer.app.ui.auth.LoginActivity;
import com.keralaexplorer.app.ui.map.DestinationMapActivity;
import com.keralaexplorer.app.ui.theme.ThemeChecks;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.InetAddress;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.HttpUrl;

/**
 * M3 on the device: guest entry from login, destination list, search, empty and error states,
 * and details, against MockWebServer. Every destination here is a synthetic placeholder, not
 * catalogue data (Q-19).
 */
@RunWith(AndroidJUnit4.class)
public class GuestCatalogueInstrumentedTest {

    private static final long TIMEOUT_MS = 15_000;

    private static final String ITEM_1 = "{\"id\":1,\"slug\":\"synthetic-a\",\"name\":\"Synthetic Place A\","
            + "\"short_description\":\"Synthetic test entry A.\","
            + "\"district\":{\"code\":\"ERNAKULAM\",\"name\":\"Ernakulam\"},"
            + "\"primary_category\":{\"code\":\"TEST\",\"name\":\"Test category\"},"
            + "\"category_codes\":[\"TEST\"],\"latitude\":9.5,\"longitude\":76.5,\"visit_minutes\":90,"
            + "\"visit_duration_basis\":\"CURATED\",\"opening_hours_status\":\"UNKNOWN\","
            + "\"image_url\":null,\"image_alt_text\":null,\"is_active\":true}";
    private static final String ITEM_2 = "{\"id\":2,\"slug\":\"synthetic-b\",\"name\":\"Synthetic Place B\","
            + "\"short_description\":null,\"district\":null,\"primary_category\":null,"
            + "\"category_codes\":[],\"latitude\":9.6,\"longitude\":76.6,\"visit_minutes\":null,"
            + "\"visit_duration_basis\":null,\"opening_hours_status\":\"UNVERIFIED\","
            + "\"image_url\":null,\"image_alt_text\":null,\"is_active\":true}";
    private static final String DETAIL_1 = ITEM_1.substring(0, ITEM_1.length() - 1)
            + ",\"description\":null,\"location_text\":null,"
            + "\"categories\":[{\"code\":\"TEST\",\"name\":\"Test category\"}],\"opening_hours\":[],"
            + "\"closed_days_of_week\":null,\"opening_hours_warning\":\"HOURS_UNKNOWN\","
            + "\"entry_fee\":{\"status\":\"UNKNOWN\",\"domestic_adult_inr\":null,\"foreign_adult_inr\":null},"
            + "\"website_url\":null,\"notes\":null,\"image\":null,"
            + "\"source\":{\"name\":\"Synthetic source\",\"url\":null,\"retrieved_on\":null},"
            + "\"last_verified_on\":null}";

    enum Mode { NORMAL, EMPTY, FAIL_ONCE, SLOW_EMPTY }

    /** Holds the first destinations response in {@link Mode#SLOW_EMPTY} until released. */
    private final CountDownLatch release = new CountDownLatch(1);

    private volatile Mode mode = Mode.NORMAL;
    private final AtomicInteger destinationRequests = new AtomicInteger();
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private MockWebServer server;
    private AppContainer original;
    private final MemoryTokenStore tokens = new MemoryTokenStore();

    @Before
    public void setUp() throws Exception {
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @NonNull
            @Override
            public MockResponse dispatch(@NonNull RecordedRequest request) {
                requests.add(request);
                String path = request.getUrl().encodedPath();
                switch (path) {
                    case "/api/v1/districts":
                        return json(200, "[{\"code\":\"ERNAKULAM\",\"name\":\"Ernakulam\"},"
                                + "{\"code\":\"IDUKKI\",\"name\":\"Idukki\"}]");
                    case "/api/v1/categories":
                        return json(200, "[{\"code\":\"TEST\",\"name\":\"Test category\"}]");
                    case "/api/v1/destinations/markers":
                        return json(200, "{\"items\":[]}");
                    case "/api/v1/destinations":
                        int n = destinationRequests.incrementAndGet();
                        if (mode == Mode.SLOW_EMPTY) {
                            awaitRelease();
                        }
                        if (mode == Mode.FAIL_ONCE && n == 1) {
                            return json(503, "{\"error\":{\"code\":\"SERVICE_UNAVAILABLE\","
                                    + "\"message\":\"m\",\"details\":[],\"request_id\":\"r\"}}");
                        }
                        String q = request.getUrl().queryParameter("q");
                        if (mode == Mode.EMPTY || mode == Mode.SLOW_EMPTY || "zzzz".equals(q)) {
                            return json(200, "{\"items\":[],\"page\":1,\"page_size\":20,"
                                    + "\"total_items\":0,\"total_pages\":0}");
                        }
                        return json(200, "{\"items\":[" + ITEM_1 + "," + ITEM_2 + "],\"page\":1,"
                                + "\"page_size\":20,\"total_items\":2,\"total_pages\":1}");
                    case "/api/v1/destinations/1":
                        return json(200, DETAIL_1);
                    default:
                        return json(404, "{\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"m\","
                                + "\"details\":[],\"request_id\":\"r\"}}");
                }
            }
        });
        server.start(InetAddress.getLoopbackAddress(), 0);
        String baseUrl = new HttpUrl.Builder().scheme("http").host("10.0.2.2")
                .port(server.getPort()).encodedPath("/api/v1/").build().toString();
        original = AppContainer.get();
        AppContainer.replaceForTesting(new AppContainer(tokens, baseUrl, ApiClient.newClientBuilder()
                .socketFactory(LoopbackSocketFactoryAccess.create(server.getPort()))
                .build()));
    }

    @After
    public void tearDown() {
        release.countDown();
        AppContainer.replaceForTesting(original);
        server.close();
    }

    @Test
    public void guestButton_opensTheList_withoutAnAccount() {
        // The local-network prompt is covered by the M2 checks; grant it so login stays resumed.
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(
                    InstrumentationRegistry.getInstrumentation().getTargetContext().getPackageName(),
                    "android.permission.ACCESS_LOCAL_NETWORK");
        }
        try (ActivityScenario<LoginActivity> ignored = ActivityScenario.launch(LoginActivity.class)) {
            View guest = waitForActivity(LoginActivity.class).findViewById(R.id.guestButton);
            onMain(guest::performClick);

            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);
            assertEquals(list.getString(R.string.catalogue_guest_subtitle),
                    String.valueOf(((com.google.android.material.appbar.MaterialToolbar)
                            list.findViewById(R.id.toolbar)).getSubtitle()));
            assertNull(tokens.read());
            for (RecordedRequest request : requests) {
                assertNull(request.getHeaders().get("Authorization"));
            }
        }
    }

    @Test
    public void search_withoutMatches_showsNoResults_andClearRestoresTheList() {
        try (ActivityScenario<DestinationListActivity> ignored = launchList()) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);
            TextView search = list.findViewById(R.id.searchInput);
            onMain(() -> {
                search.setText("zzzz");
                search.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
            });
            waitUntil(() -> text(list, R.id.stateTitle)
                    .equals(list.getString(R.string.catalogue_no_results_title)));
            assertTrue(lastDestinationsRequest().getUrl().queryParameter("q").equals("zzzz"));
            // No matches in a non-empty catalogue is not the empty-catalogue state.
            assertControls(list, true);
            assertEquals("zzzz", text(list, R.id.searchInput));

            onMain(() -> list.findViewById(R.id.stateAction).performClick());
            waitUntil(() -> itemCount(list) == 2);
            assertNull(lastDestinationsRequest().getUrl().queryParameter("q"));
        }
    }

    @Test
    public void tooShortSearch_isRejectedOnTheDevice() {
        try (ActivityScenario<DestinationListActivity> ignored = launchList()) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);
            int before = destinationRequests.get();
            TextView search = list.findViewById(R.id.searchInput);
            onMain(() -> {
                search.setText("a");
                search.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
            });
            com.google.android.material.textfield.TextInputLayout layout =
                    list.findViewById(R.id.searchLayout);
            waitUntil(() -> layout.getError() != null);
            assertEquals(list.getString(R.string.catalogue_search_too_short),
                    String.valueOf(layout.getError()));
            assertEquals(before, destinationRequests.get());
        }
    }

    @Test
    public void emptyCatalogue_showsTheEmptyState_disablesSearchAndFilters_andKeepsTheMap() {
        mode = Mode.EMPTY;
        try (ActivityScenario<DestinationListActivity> ignored = launchList()) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> text(list, R.id.stateTitle)
                    .equals(list.getString(R.string.catalogue_empty_title)));
            assertEquals(list.getString(R.string.catalogue_empty_message),
                    text(list, R.id.stateMessage));
            assertEquals(View.GONE, list.findViewById(R.id.list).getVisibility());
            assertEquals(View.GONE, list.findViewById(R.id.stateAction).getVisibility());
            // Districts and categories have options here, so only the empty catalogue disables them.
            waitUntil(() -> optionsLoaded(list));
            assertControls(list, false);

            MenuItem map = menuItem(list, R.id.action_map);
            assertTrue(map.isVisible());
            assertTrue(map.isEnabled());
            onMain(() -> ((com.google.android.material.appbar.MaterialToolbar)
                    list.findViewById(R.id.toolbar)).getMenu().performIdentifierAction(
                    R.id.action_map, 0));
            DestinationMapActivity mapScreen = waitForActivity(DestinationMapActivity.class);
            waitUntil(() -> text(mapScreen, R.id.statusText)
                    .equals(mapScreen.getString(R.string.map_empty)));
        }
    }

    @Test
    public void whileLoading_searchAndFiltersStayAvailable() {
        mode = Mode.SLOW_EMPTY;
        // Started directly, not with ActivityScenario.launch: that waits for the main thread to
        // go idle, which the animating loading indicator can prevent until the held response
        // reaches the client's read timeout, so the loading state was sometimes already over.
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        context.startActivity(DestinationListActivity.intent(context, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        try {
            // The loading indicator animates, so the main thread is never idle here: poll
            // without waiting for idle.
            DestinationListActivity[] found = new DestinationListActivity[1];
            pollUntil(() -> (found[0] = resumed(DestinationListActivity.class)) != null);
            DestinationListActivity list = found[0];
            pollUntil(() -> optionsLoaded(list) && text(list, R.id.stateTitle)
                    .equals(list.getString(R.string.catalogue_loading)));
            assertControls(list, true);

            release.countDown();
            waitUntil(() -> text(list, R.id.stateTitle)
                    .equals(list.getString(R.string.catalogue_empty_title)));
            assertControls(list, false);
        } finally {
            release.countDown();
            finishDestinationLists();
        }
    }

    /** Finishes the list started without ActivityScenario and waits (best effort) until it is gone. */
    private static void finishDestinationLists() {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        boolean[] alive = new boolean[1];
        do {
            onMain(() -> {
                alive[0] = false;
                for (Stage stage : Stage.values()) {
                    if (stage == Stage.DESTROYED) {
                        continue;
                    }
                    for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                            .getActivitiesInStage(stage)) {
                        if (activity instanceof DestinationListActivity) {
                            alive[0] = true;
                            activity.finish();
                        }
                    }
                }
            });
            if (alive[0]) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        } while (alive[0] && System.currentTimeMillis() < deadline);
    }

    /** Phase 2: list, error state and details stay dark and readable with the system light. */
    @Test
    public void theme_listErrorAndDetails_areDarkAndReadable_inSystemLightMode() throws Exception {
        ThemeChecks.inSystemMode("no", () -> {
            mode = Mode.FAIL_ONCE;
            try (ActivityScenario<DestinationListActivity> ignored = launchList()) {
                DestinationListActivity list = waitForActivity(DestinationListActivity.class);
                waitUntil(() -> text(list, R.id.stateTitle)
                        .equals(list.getString(R.string.catalogue_error_title)));
                ThemeChecks.assertDarkWindow(list);
                ThemeChecks.assertReadable(list);
                ThemeChecks.screenshot("catalogue_error", list);

                onMain(() -> list.findViewById(R.id.stateAction).performClick());
                waitUntil(() -> itemCount(list) == 2 && optionsLoaded(list));
                ThemeChecks.assertDarkWindow(list);
                ThemeChecks.assertReadable(list);
                ThemeChecks.screenshot("catalogue_list", list);

                onMain(() -> {
                    RecyclerView recycler = list.findViewById(R.id.list);
                    recycler.findViewHolderForAdapterPosition(0).itemView.performClick();
                });
                DestinationDetailActivity detail =
                        waitForActivity(DestinationDetailActivity.class);
                waitUntil(() -> text(detail, R.id.name).equals("Synthetic Place A"));
                ThemeChecks.assertDarkWindow(detail);
                ThemeChecks.assertReadable(detail);
                ThemeChecks.screenshot("catalogue_detail", detail);
            }
        });
    }

    @Test
    public void nonEmptyCatalogue_keepsSearchAndFiltersUsable() {
        try (ActivityScenario<DestinationListActivity> ignored = launchList()) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2 && optionsLoaded(list));
            assertControls(list, true);

            onMain(() -> {
                AutoCompleteTextView district = list.findViewById(R.id.districtInput);
                district.getOnItemClickListener().onItemClick(null, null, 2, 0);
            });
            waitUntil(() -> "IDUKKI".equals(
                    lastDestinationsRequest().getUrl().queryParameter("district")));
            waitUntil(() -> itemCount(list) == 2);
            assertControls(list, true);
        }
    }

    /** Search, district and category controls are all enabled, or all disabled with the reason. */
    private static void assertControls(@NonNull DestinationListActivity list, boolean available) {
        onMain(() -> {
            TextInputLayout search = list.findViewById(R.id.searchLayout);
            assertEquals("search layout", available, search.isEnabled());
            assertEquals("search input", available, list.findViewById(R.id.searchInput).isEnabled());
            assertEquals("district", available, list.findViewById(R.id.districtLayout).isEnabled());
            assertEquals("district input", available,
                    list.findViewById(R.id.districtInput).isEnabled());
            assertEquals("category", available, list.findViewById(R.id.categoryLayout).isEnabled());
            assertEquals("category input", available,
                    list.findViewById(R.id.categoryInput).isEnabled());
            if (available) {
                assertNull(search.getHelperText());
            } else {
                assertTrue(search.isHelperTextEnabled());
                assertEquals(list.getString(R.string.catalogue_search_unavailable),
                        String.valueOf(search.getHelperText()));
            }
        });
    }

    /** True once both filters hold their options ("All …" plus the mock's entries). */
    private static boolean optionsLoaded(@NonNull DestinationListActivity list) {
        boolean[] loaded = new boolean[1];
        onMain(() -> loaded[0] = optionCount(list, R.id.districtInput) == 3
                && optionCount(list, R.id.categoryInput) == 2);
        return loaded[0];
    }

    private static int optionCount(@NonNull DestinationListActivity list, int id) {
        AutoCompleteTextView view = list.findViewById(id);
        return view.getAdapter() == null ? 0 : view.getAdapter().getCount();
    }

    @NonNull
    private static MenuItem menuItem(@NonNull DestinationListActivity list, int id) {
        MenuItem[] item = new MenuItem[1];
        onMain(() -> item[0] = ((com.google.android.material.appbar.MaterialToolbar)
                list.findViewById(R.id.toolbar)).getMenu().findItem(id));
        return item[0];
    }

    private void awaitRelease() {
        try {
            release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    public void serverError_showsRetry_andRetryLoads() {
        mode = Mode.FAIL_ONCE;
        try (ActivityScenario<DestinationListActivity> ignored = launchList()) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> text(list, R.id.stateTitle)
                    .equals(list.getString(R.string.catalogue_error_title)));
            assertEquals(list.getString(R.string.error_service_unavailable),
                    text(list, R.id.stateMessage));
            // An API failure is not an empty catalogue: search and filters stay available.
            assertControls(list, true);
            onMain(() -> list.findViewById(R.id.stateAction).performClick());
            waitUntil(() -> itemCount(list) == 2);
        }
    }

    @Test
    public void openingADestination_showsDetails_withUnknownsStated_andBackReturns() {
        try (ActivityScenario<DestinationListActivity> ignored = launchList()) {
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            waitUntil(() -> itemCount(list) == 2);
            onMain(() -> {
                RecyclerView recycler = list.findViewById(R.id.list);
                RecyclerView.ViewHolder holder = recycler.findViewHolderForAdapterPosition(0);
                holder.itemView.performClick();
            });

            DestinationDetailActivity detail = waitForActivity(DestinationDetailActivity.class);
            waitUntil(() -> text(detail, R.id.name).equals("Synthetic Place A"));
            String all = allText(detail.findViewById(R.id.content));
            assertTrue(all, all.contains(detail.getString(R.string.hours_unknown)));
            assertTrue(all, all.contains(detail.getString(R.string.fee_unknown)));
            assertTrue(all, all.contains(detail.getString(R.string.detail_never_verified)));
            assertTrue(all, all.contains(detail.getString(R.string.detail_not_provided)));
            assertTrue(all, all.contains("Ernakulam"));
            assertTrue(all, all.contains("Test category"));
            assertEquals(View.GONE, detail.findViewById(R.id.websiteButton).getVisibility());
            assertEquals(View.GONE, detail.findViewById(R.id.image).getVisibility());

            onMain(() -> {
                com.google.android.material.appbar.MaterialToolbar toolbar =
                        detail.findViewById(R.id.toolbar);
                View up = null;
                for (int i = 0; i < toolbar.getChildCount(); i++) {
                    View child = toolbar.getChildAt(i);
                    if (child instanceof android.widget.ImageButton) {
                        up = child;
                    }
                }
                up.performClick();
            });
            waitUntil(detail::isFinishing);
            waitForActivity(DestinationListActivity.class);
        }
    }

    @NonNull
    private ActivityScenario<DestinationListActivity> launchList() {
        Intent intent = DestinationListActivity.intent(
                InstrumentationRegistry.getInstrumentation().getTargetContext(), true);
        return ActivityScenario.launch(intent);
    }

    @NonNull
    private RecordedRequest lastDestinationsRequest() {
        RecordedRequest last = null;
        for (RecordedRequest request : requests) {
            if (request.getUrl().encodedPath().equals("/api/v1/destinations")) {
                last = request;
            }
        }
        if (last == null) {
            fail("no destinations request");
        }
        return last;
    }

    private static int itemCount(@NonNull Activity activity) {
        int[] count = new int[1];
        onMain(() -> {
            RecyclerView recycler = activity.findViewById(R.id.list);
            count[0] = recycler.getVisibility() == View.VISIBLE && recycler.getAdapter() != null
                    ? recycler.getAdapter().getItemCount() : -1;
        });
        return count[0];
    }

    @NonNull
    private static String text(@NonNull Activity activity, int id) {
        String[] value = new String[1];
        onMain(() -> value[0] = String.valueOf(((TextView) activity.findViewById(id)).getText()));
        return value[0];
    }

    @NonNull
    private static String allText(@NonNull View root) {
        StringBuilder out = new StringBuilder();
        onMain(() -> collect(root, out));
        return out.toString();
    }

    private static void collect(@NonNull View view, @NonNull StringBuilder out) {
        if (view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof TextView) {
            out.append(((TextView) view).getText()).append('\n');
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collect(group.getChildAt(i), out);
            }
        }
    }

    /** The resumed activity of {@code type}, or null. */
    @SuppressWarnings("unchecked")
    @Nullable
    private static <T extends Activity> T resumed(@NonNull Class<T> type) {
        Object[] found = new Object[1];
        onMain(() -> {
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)) {
                if (type.isInstance(activity)) {
                    found[0] = activity;
                }
            }
        });
        return (T) found[0];
    }

    /** Like {@link #waitUntil} but without waiting for the main thread to go idle. */
    private static void pollUntil(@NonNull BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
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

    @SuppressWarnings("unchecked")
    @NonNull
    private static <T extends Activity> T waitForActivity(@NonNull Class<T> type) {
        Object[] found = new Object[1];
        waitUntil(() -> {
            onMain(() -> {
                Collection<Activity> resumed = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED);
                found[0] = null;
                for (Activity activity : resumed) {
                    if (type.isInstance(activity)) {
                        found[0] = activity;
                    }
                }
            });
            return found[0] != null;
        });
        return (T) found[0];
    }

    private static void waitUntil(@NonNull BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            if (condition.getAsBoolean()) {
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

    /** No session: guests browse without tokens. */
    private static final class MemoryTokenStore implements TokenStore {
        @Nullable
        private StoredTokens tokens;

        @Nullable
        @Override
        public synchronized StoredTokens read() {
            return tokens;
        }

        @Override
        public synchronized void save(@NonNull StoredTokens tokens) {
            this.tokens = tokens;
        }

        @Override
        public synchronized void clear() {
            tokens = null;
        }
    }
}
