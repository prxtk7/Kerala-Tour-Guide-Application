package com.keralaexplorer.app.ui.catalogue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.model.DestinationDetailResponse.EntryFee;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.network.LoopbackSocketFactoryAccess;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.InetAddress;
import java.util.function.BooleanSupplier;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.HttpUrl;

/**
 * Entry fee display on the destination detail screen, against the real string resources. A charge
 * with no amount for either visitor type gets one neutral line instead of two "amount not known"
 * lines; every other combination keeps its earlier wording. Child and camera fees have no fields
 * and are carried only by the notes, which stay visible. Every destination here is a synthetic
 * placeholder, not catalogue data (Q-19).
 */
@RunWith(AndroidJUnit4.class)
public class DestinationFeeDisplayInstrumentedTest {

    private static final long TIMEOUT_MS = 15_000;
    private static final long ID = 7;

    private static final String PAID_NO_AMOUNTS_MESSAGE =
            "Entry fee charged. Amounts by visitor type not confirmed.";

    private static final String PUBLISHED_NOTE =

            "Published amounts, not verified as current prices. Check before visiting.";
    private static final String SYNTHETIC_NOTES = "Published adult entry fee: ₹50; children (5–12) "
            + "₹10; nationality-specific applicability not stated; foreign-visitor and camera fees "
            + "not stated (synthetic test note).";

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

    // --- fee(): every status and amount combination -------------------------------------------

    @Test
    public void paid_withNoAdultAmounts_showsTheNeutralMessageOnly() {
        Resources res = resources();
        String shown = DestinationDetailActivity.fee(res, new EntryFee("PAID", null, null));
        assertEquals(PAID_NO_AMOUNTS_MESSAGE, shown);
        assertEquals(res.getString(R.string.fee_paid_amounts_not_listed), shown);
        assertFalse(shown, shown.contains(res.getString(R.string.fee_domestic_unknown)));
        assertFalse(shown, shown.contains(res.getString(R.string.fee_foreign_unknown)));
        assertFalse(shown, shown.contains("₹"));
        assertFalse(shown, shown.contains("0"));
    }

    @Test
    public void paid_withBothAmounts_isUnchanged() {
        assertEquals("Indian adult: ₹120\nForeign adult: ₹500",
                DestinationDetailActivity.fee(resources(), new EntryFee("PAID", 120, 500)));
    }

    @Test
    public void paid_withDomesticOnly_isUnchanged() {
        assertEquals("Indian adult: ₹40\nForeign adult: amount not known",
                DestinationDetailActivity.fee(resources(), new EntryFee("PAID", 40, null)));
    }

    @Test
    public void paid_withForeignOnly_isUnchanged() {
        assertEquals("Indian adult: amount not known\nForeign adult: ₹600",
                DestinationDetailActivity.fee(resources(), new EntryFee("PAID", null, 600)));
    }

    @Test
    public void paid_withAZeroAmount_isShownAsGiven() {
        // An explicit amount is displayed as stored; only absent amounts trigger the new line.
        assertEquals("Indian adult: ₹0\nForeign adult: amount not known",
                DestinationDetailActivity.fee(resources(), new EntryFee("PAID", 0, null)));
    }

    @Test
    public void free_varies_andUnknown_areUnchanged() {
        Resources res = resources();
        assertEquals("Free entry",
                DestinationDetailActivity.fee(res, new EntryFee("FREE", null, null)));
        assertEquals("Entry fee varies",
                DestinationDetailActivity.fee(res, new EntryFee("VARIES", null, null)));
        assertEquals("Entry fee unknown",
                DestinationDetailActivity.fee(res, new EntryFee("UNKNOWN", null, null)));
        assertEquals("Entry fee unknown", DestinationDetailActivity.fee(res, null));
        assertEquals("Entry fee unknown",
                DestinationDetailActivity.fee(res, new EntryFee(null, null, null)));
        assertEquals("Entry fee unknown",
                DestinationDetailActivity.fee(res, new EntryFee("SOMETHING_NEW", 10, 20)));
    }

    // --- The detail screen ----------------------------------------------------------------------

    @Test
    public void screen_paidWithNoAmounts_showsTheMessage_andKeepsTheNotesVisible() {
        detailBody = detail("{\"status\":\"PAID\",\"domestic_adult_inr\":null,"
                + "\"foreign_adult_inr\":null}", SYNTHETIC_NOTES);
        try (ActivityScenario<DestinationDetailActivity> ignored = launchDetail()) {
            DestinationDetailActivity detail = waitForLoaded();
            assertEquals(PAID_NO_AMOUNTS_MESSAGE, factValue(detail, R.id.feeFact));

            String all = allText(detail.findViewById(R.id.content));
            assertFalse(all, all.contains(detail.getString(R.string.fee_domestic_unknown)));
            assertFalse(all, all.contains(detail.getString(R.string.fee_foreign_unknown)));

            // The published amount, child fee and camera wording remain readable under Notes.
            assertEquals(View.VISIBLE, visibility(detail, R.id.notesFact));
            assertEquals(detail.getString(R.string.detail_notes), factLabel(detail, R.id.notesFact));
            assertEquals(SYNTHETIC_NOTES, factValue(detail, R.id.notesFact));
        }
    }

    @Test
    public void screen_paidWithNoAmounts_andNoNotes_stillShowsTheMessage() {
        detailBody = detail("{\"status\":\"PAID\"}", null);
        try (ActivityScenario<DestinationDetailActivity> ignored = launchDetail()) {
            DestinationDetailActivity detail = waitForLoaded();
            assertEquals(PAID_NO_AMOUNTS_MESSAGE, factValue(detail, R.id.feeFact));
            assertEquals(View.GONE, visibility(detail, R.id.notesFact));
        }
    }

    @Test
    public void screen_paidWithDomesticOnly_addsThePublishedNote_andNotesStayVisible() {
        detailBody = detail("{\"status\":\"PAID\",\"domestic_adult_inr\":40,"
                + "\"foreign_adult_inr\":null}", "Children ₹10; camera fee ₹25 (synthetic).");
        try (ActivityScenario<DestinationDetailActivity> ignored = launchDetail()) {
            DestinationDetailActivity detail = waitForLoaded();
            assertEquals("Indian adult: ₹40\nForeign adult: amount not known\n"
                    + PUBLISHED_NOTE, factValue(detail, R.id.feeFact));
            assertEquals(View.VISIBLE, visibility(detail, R.id.notesFact));
            assertEquals("Children ₹10; camera fee ₹25 (synthetic).",
                    factValue(detail, R.id.notesFact));
            String all = allText(detail.findViewById(R.id.content));
            assertFalse(all, all.contains(PAID_NO_AMOUNTS_MESSAGE));
        }
    }

    @Test
    public void screen_paidWithBothAmounts_addsThePublishedNote() {
        detailBody = detail("{\"status\":\"PAID\",\"domestic_adult_inr\":120,"
                + "\"foreign_adult_inr\":500}", null);
        try (ActivityScenario<DestinationDetailActivity> ignored = launchDetail()) {
            DestinationDetailActivity detail = waitForLoaded();
            assertEquals("Indian adult: ₹120\nForeign adult: ₹500\n" + PUBLISHED_NOTE,
                    factValue(detail, R.id.feeFact));
        }
    }

    @Test
    public void screen_free_isUnchanged() {
        detailBody = detail("{\"status\":\"FREE\",\"domestic_adult_inr\":null,"
                + "\"foreign_adult_inr\":null}", null);
        try (ActivityScenario<DestinationDetailActivity> ignored = launchDetail()) {
            DestinationDetailActivity detail = waitForLoaded();
            assertEquals("Free entry", factValue(detail, R.id.feeFact));
        }
    }

    // --- Helpers ----------------------------------------------------------------------------------

    @NonNull
    private static String detail(@NonNull String entryFee, @Nullable String notes) {
        return "{\"id\":" + ID + ",\"slug\":\"synthetic-fee\",\"name\":\"Synthetic Fee Place\","
                + "\"short_description\":null,"
                + "\"district\":{\"code\":\"ERNAKULAM\",\"name\":\"Ernakulam\"},"
                + "\"primary_category\":{\"code\":\"TEST\",\"name\":\"Test category\"},"
                + "\"category_codes\":[\"TEST\"],\"latitude\":9.5,\"longitude\":76.5,"
                + "\"visit_minutes\":60,\"visit_duration_basis\":\"CURATED\","
                + "\"opening_hours_status\":\"UNKNOWN\",\"image_url\":null,\"image_alt_text\":null,"
                + "\"is_active\":true,\"description\":null,\"location_text\":null,"
                + "\"categories\":[{\"code\":\"TEST\",\"name\":\"Test category\"}],"
                + "\"opening_hours\":[],\"closed_days_of_week\":null,"
                + "\"opening_hours_warning\":\"HOURS_UNKNOWN\","
                + "\"entry_fee\":" + entryFee + ",\"website_url\":null,"
                + "\"notes\":" + (notes == null ? "null" : "\"" + notes + "\"") + ","
                + "\"image\":null,"
                + "\"source\":{\"name\":\"Synthetic source\",\"url\":null,\"retrieved_on\":null},"
                + "\"last_verified_on\":null}";
    }

    @NonNull
    private static Resources resources() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext().getResources();
    }

    @NonNull
    private static ActivityScenario<DestinationDetailActivity> launchDetail() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent intent = DestinationDetailActivity.intent(context, ID, "Synthetic Fee Place");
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
        return factText(activity, factId, R.id.factValue);
    }

    @NonNull
    private static String factLabel(@NonNull Activity activity, int factId) {
        return factText(activity, factId, R.id.factLabel);
    }

    @NonNull
    private static String factText(@NonNull Activity activity, int factId, int textId) {
        String[] value = new String[1];
        onMain(() -> value[0] = String.valueOf(((TextView) activity.findViewById(factId)
                .findViewById(textId)).getText()));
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
