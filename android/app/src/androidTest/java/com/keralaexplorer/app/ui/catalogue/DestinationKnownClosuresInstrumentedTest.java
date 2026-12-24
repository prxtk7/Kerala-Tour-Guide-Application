package com.keralaexplorer.app.ui.catalogue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.google.gson.Gson;
import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.model.DestinationDetailResponse;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.network.LoopbackSocketFactoryAccess;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.InetAddress;
import java.util.List;
import java.util.function.BooleanSupplier;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.HttpUrl;

/**
 * Planner 1.2: known weekly closures on the destination detail screen, against the real string
 * resources. A closure published by a source is shown on its own line ("Closed on Mondays
 * (published by source)") and on its weekday, while unverified hours keep their "not verified"
 * wording and a weekday without hours stays "No hours listed". Every destination here is a
 * synthetic placeholder shaped like a catalogue record, not catalogue data (Q-19).
 */
@RunWith(AndroidJUnit4.class)
public class DestinationKnownClosuresInstrumentedTest {

    private static final long TIMEOUT_MS = 15_000;
    private static final long ID = 8;

    private static final String CLOSED_MONDAYS = "Closed on Mondays (published by source)";
    private static final String NOT_VERIFIED =
            "Opening hours not verified. These hours are not verified and may be incomplete.";
    /** Tuesday–Sunday 09:00–13:00 and 14:00–17:00, no Monday rows. */
    private static final String PALACE_HOURS;

    static {
        StringBuilder periods = new StringBuilder("[");
        for (int day = 2; day <= 7; day++) {
            if (day > 2) {
                periods.append(',');
            }
            periods.append("{\"day_of_week\":").append(day)
                    .append(",\"open_time\":\"09:00\",\"close_time\":\"13:00\"},")
                    .append("{\"day_of_week\":").append(day)
                    .append(",\"open_time\":\"14:00\",\"close_time\":\"17:00\"}");
        }
        PALACE_HOURS = periods.append(']').toString();
    }

    private volatile String detailBody;
    private MockWebServer server;
    private AppContainer original;

    @Before
    public void setUp() throws Exception {
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @NonNull
            @Override
            public MockResponse dispatch(@NonNull RecordedRequest request) {
                if (request.getUrl().encodedPath().equals("/api/v1/destinations/" + ID)
                        && detailBody != null) {
                    return json(200, detailBody);
                }
                return json(404, "{\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"m\","
                        + "\"details\":[],\"request_id\":\"r\"}}");
            }
        });
        server.start(InetAddress.getLoopbackAddress(), 0);
        String baseUrl = new HttpUrl.Builder().scheme("http").host("10.0.2.2")
                .port(server.getPort()).encodedPath("/api/v1/").build().toString();
        original = AppContainer.get();
        AppContainer.replaceForTesting(new AppContainer(new MemoryTokenStore(), baseUrl,
                ApiClient.newClientBuilder()
                        .socketFactory(LoopbackSocketFactoryAccess.create(server.getPort()))
                        .build()));
    }

    @After
    public void tearDown() {
        AppContainer.replaceForTesting(original);
        server.close();
    }

    // --- hours(): text for each status ----------------------------------------------------------

    @Test
    public void unverifiedHours_withMondayClosure_showTheClosureApartFromTheStatus() {
        String shown = DestinationDetailActivity.hours(resources(),
                parse(body("UNVERIFIED", PALACE_HOURS, "null", "[1]", "\"HOURS_UNVERIFIED\"")));
        String[] lines = shown.split("\n");
        assertEquals(NOT_VERIFIED, lines[0]);
        assertEquals(CLOSED_MONDAYS, lines[1]);
        assertEquals("Monday: Closed (published by source)", lines[2]);
        assertEquals("Tuesday: 09:00–13:00, 14:00–17:00", lines[3]);
        assertEquals("Sunday: 09:00–13:00, 14:00–17:00", lines[8]);
        assertEquals(9, lines.length);
        // Not presented as verified: no plain "Closed" day and no "verified" status line.
        assertFalse(shown, shown.contains(": Closed\n") || shown.endsWith(": Closed"));
        assertFalse(shown, shown.contains(resources().getString(R.string.hours_verified)));
    }

    @Test
    public void unverifiedHours_withoutPeriodsOrClosure_areUnchanged() {
        // Shaped like an UNVERIFIED record with no periods and no known closure.
        String shown = DestinationDetailActivity.hours(resources(),
                parse(body("UNVERIFIED", "[]", "null", "[]", "\"HOURS_UNVERIFIED\"")));
        String[] lines = shown.split("\n");
        assertEquals(NOT_VERIFIED, lines[0]);
        assertEquals("Monday: No hours listed", lines[1]);
        assertEquals(8, lines.length);
        assertFalse(shown, shown.contains("published by source"));
    }

    @Test
    public void unverifiedHours_withoutClosure_keepMondayUnknown() {
        String shown = DestinationDetailActivity.hours(resources(),
                parse(body("UNVERIFIED", PALACE_HOURS, "null", "[]", "\"HOURS_UNVERIFIED\"")));
        assertTrue(shown, shown.contains("Monday: No hours listed"));
        assertFalse(shown, shown.contains("published by source"));
    }

    @Test
    public void olderServerWithoutTheField_showsNoClosure() {
        String json = body("UNVERIFIED", PALACE_HOURS, "null", "[1]", "\"HOURS_UNVERIFIED\"")
                .replace("\"known_closed_days_of_week\":[1],", "");
        DestinationDetailResponse detail = parse(json);
        assertTrue(detail.getKnownClosedDaysOfWeek().isEmpty());
        assertFalse(DestinationDetailActivity.hours(resources(), detail)
                .contains("published by source"));
    }

    @Test
    public void unknownHours_withClosure_addOnlyTheClosureLine() {
        String shown = DestinationDetailActivity.hours(resources(),
                parse(body("UNKNOWN", "[]", "null", "[1]", "\"HOURS_UNKNOWN\"")));
        assertEquals("Opening hours unknown\n" + CLOSED_MONDAYS, shown);
    }

    @Test
    public void verifiedHours_withClosure_keepTheVerifiedClosedDay() {
        String shown = DestinationDetailActivity.hours(resources(),
                parse(body("VERIFIED", PALACE_HOURS, "[1]", "[1]", "null")));
        String[] lines = shown.split("\n");
        assertEquals(CLOSED_MONDAYS, lines[0]);
        assertEquals("Monday: Closed", lines[1]);
        assertEquals(8, lines.length);
    }

    @Test
    public void severalClosedDays_areJoinedInWeekOrder() {
        Resources res = resources();
        assertNull(DestinationDetailActivity.knownClosures(res, List.of()));
        assertEquals(CLOSED_MONDAYS, DestinationDetailActivity.knownClosures(res, List.of(1)));
        assertEquals("Closed on Mondays and Saturdays (published by source)",
                DestinationDetailActivity.knownClosures(res, List.of(1, 6)));
        assertEquals("Closed on Mondays, Tuesdays and Sundays (published by source)",
                DestinationDetailActivity.knownClosures(res, List.of(1, 2, 7)));
        assertEquals(List.of(1, 6), DestinationFacts.knownClosedDays(
                parse(body("UNKNOWN", "[]", "null", "[6,1,1,9,0]", "\"HOURS_UNKNOWN\""))));
    }

    // --- The detail screen ----------------------------------------------------------------------

    @Test
    public void screen_unverifiedWithMondayClosure_showsTheClosureInTheHoursFact() {
        detailBody = body("UNVERIFIED", PALACE_HOURS, "null", "[1]", "\"HOURS_UNVERIFIED\"");
        try (ActivityScenario<DestinationDetailActivity> ignored = launchDetail()) {
            DestinationDetailActivity detail = waitForLoaded();
            String hours = factValue(detail, R.id.hoursFact);
            assertTrue(hours, hours.startsWith(NOT_VERIFIED + "\n" + CLOSED_MONDAYS + "\n"));
            assertTrue(hours, hours.contains("Monday: Closed (published by source)"));
        }
    }

    @Test
    public void screen_unverifiedWithoutPeriods_isUnchanged() {
        detailBody = body("UNVERIFIED", "[]", "null", "[]", "\"HOURS_UNVERIFIED\"");
        try (ActivityScenario<DestinationDetailActivity> ignored = launchDetail()) {
            DestinationDetailActivity detail = waitForLoaded();
            String hours = factValue(detail, R.id.hoursFact);
            assertTrue(hours, hours.startsWith(NOT_VERIFIED + "\nMonday: No hours listed"));
            assertFalse(hours, hours.contains("published by source"));
        }
    }

    // --- Helpers ----------------------------------------------------------------------------------

    @NonNull
    private static String body(@NonNull String status, @NonNull String hours,
            @NonNull String closedDays, @NonNull String knownClosedDays, @NonNull String warning) {
        return "{\"id\":" + ID + ",\"slug\":\"synthetic-palace\",\"name\":\"Synthetic Palace\","
                + "\"short_description\":\"Synthetic.\","
                + "\"district\":{\"code\":\"ERNAKULAM\",\"name\":\"Ernakulam\"},"
                + "\"primary_category\":{\"code\":\"TEST\",\"name\":\"Test category\"},"
                + "\"category_codes\":[\"TEST\"],\"latitude\":9.5,\"longitude\":76.5,"
                + "\"visit_minutes\":60,\"visit_duration_basis\":\"CATEGORY_DEFAULT\","
                + "\"opening_hours_status\":\"" + status + "\",\"image_url\":null,"
                + "\"image_alt_text\":null,\"is_active\":true,\"description\":null,"
                + "\"location_text\":null,"
                + "\"categories\":[{\"code\":\"TEST\",\"name\":\"Test category\"}],"
                + "\"opening_hours\":" + hours + ",\"closed_days_of_week\":" + closedDays + ","
                + "\"known_closed_days_of_week\":" + knownClosedDays + ","
                + "\"opening_hours_warning\":" + warning + ","
                + "\"entry_fee\":{\"status\":\"UNKNOWN\",\"domestic_adult_inr\":null,"
                + "\"foreign_adult_inr\":null},\"website_url\":null,\"notes\":null,"
                + "\"image\":null,"
                + "\"source\":{\"name\":\"Synthetic source\",\"url\":null,\"retrieved_on\":null},"
                + "\"last_verified_on\":null}";
    }

    @NonNull
    private static DestinationDetailResponse parse(@NonNull String json) {
        return new Gson().fromJson(json, DestinationDetailResponse.class);
    }

    @NonNull
    private static Resources resources() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext().getResources();
    }

    @NonNull
    private static ActivityScenario<DestinationDetailActivity> launchDetail() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent intent = DestinationDetailActivity.intent(context, ID, "Synthetic Palace");
        return ActivityScenario.launch(intent);
    }

    @NonNull
    private static DestinationDetailActivity waitForLoaded() {
        DestinationDetailActivity[] found = new DestinationDetailActivity[1];
        waitUntil(() -> {
            onMain(() -> {
                found[0] = null;
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)) {
                    if (activity instanceof DestinationDetailActivity) {
                        found[0] = (DestinationDetailActivity) activity;
                    }
                }
            });
            return found[0] != null && visibility(found[0], R.id.content) == View.VISIBLE;
        });
        return found[0];
    }

    private static int visibility(@NonNull Activity activity, int id) {
        int[] value = new int[1];
        onMain(() -> value[0] = activity.findViewById(id).getVisibility());
        return value[0];
    }

    @NonNull
    private static String factValue(@NonNull Activity activity, int factId) {
        String[] value = new String[1];
        onMain(() -> value[0] = String.valueOf(((TextView) activity.findViewById(factId)
                .findViewById(R.id.factValue)).getText()));
        return value[0];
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
