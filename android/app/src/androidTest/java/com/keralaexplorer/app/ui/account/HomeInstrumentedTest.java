package com.keralaexplorer.app.ui.account;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.network.LoopbackSocketFactoryAccess;
import com.keralaexplorer.app.data.selection.SelectionStorage;
import com.keralaexplorer.app.data.selection.SelectionStore;
import com.keralaexplorer.app.ui.auth.LoginActivity;
import com.keralaexplorer.app.ui.catalogue.DestinationListActivity;
import com.keralaexplorer.app.ui.itinerary.ItineraryListActivity;
import com.keralaexplorer.app.ui.preferences.PreferencesActivity;
import com.keralaexplorer.app.ui.selection.SelectionActivity;
import com.keralaexplorer.app.ui.theme.ThemeChecks;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.HttpUrl;

/**
 * Homepage Redesign: the signed-in homepage ({@link AccountActivity}) against MockWebServer.
 * Order and labels, the four entries and their intents, the local selection count and its
 * refresh, entries staying usable while the profile loads and after it fails, logout, the
 * session-expired redirect, accessibility (one label per row, Button role, headings, touch
 * targets, decorative graphics hidden), 200 % text and the hero photograph (decorative, covers
 * the hero undistorted, houseboat in the photo window, hero text readable on the rendered
 * pixels). The account is a synthetic placeholder.
 */
@RunWith(AndroidJUnit4.class)
public class HomeInstrumentedTest {

    private static final long TIMEOUT_MS = 15_000;
    private static final String ME = "{\"id\":17,\"email\":\"traveller@example.com\","
            + "\"display_name\":\"Synthetic User\",\"questionnaire_completed\":true,"
            + "\"created_at\":\"2027-01-02T10:00:00Z\"}";

    /** Non-null: GET /users/me waits for it (the profile is "loading"). */
    private volatile CountDownLatch profileGate;
    private volatile boolean profileFails;
    /** /users/me answers 401 and the refresh token is rejected: the session has ended. */
    private volatile boolean sessionRejected;
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private final MemoryTokenStore tokens = new MemoryTokenStore();
    private MockWebServer server;
    private AppContainer original;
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
                switch (request.getUrl().encodedPath()) {
                    case "/api/v1/users/me":
                        CountDownLatch gate = profileGate;
                        if (gate != null) {
                            try {
                                gate.await(TIMEOUT_MS, TimeUnit.MILLISECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        }
                        if (sessionRejected) {
                            return json(401, "{\"error\":{\"code\":\"TOKEN_EXPIRED\","
                                    + "\"message\":\"m\",\"request_id\":\"r\"}}");
                        }
                        if (profileFails) {
                            return json(503, "{\"error\":{\"code\":\"SERVICE_UNAVAILABLE\","
                                    + "\"message\":\"m\",\"request_id\":\"r\"}}");
                        }
                        return json(200, ME);
                    case "/api/v1/auth/refresh":
                        return json(401, "{\"error\":{\"code\":\"REFRESH_TOKEN_INVALID\","
                                + "\"message\":\"m\",\"request_id\":\"r\"}}");
                    case "/api/v1/auth/logout":
                        return new MockResponse.Builder().code(204).build();
                    default:
                        // Screens opened from the homepage only need to start; their content
                        // is covered by their own tests.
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
        grantLocalNetwork();
    }

    @After
    public void tearDown() {
        CountDownLatch gate = profileGate;
        if (gate != null) {
            gate.countDown();
        }
        AppContainer.replaceForTesting(original);
        server.close();
    }

    // ------------------------------------------------------------------ 1, 6, 14: render

    @Test
    public void homepage_rendersInTheApprovedOrder_withGreetingCountAndAccount() {
        for (int id = 1; id <= 4; id++) {
            selection.add(id);
        }
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();

            // A → B → C → D, top to bottom, no overlap.
            assertStacked(home, R.id.brandTitle, R.id.greeting, R.id.tagline,
                    R.id.browseButton, R.id.navGroup, R.id.panel, R.id.logoutButton);
            assertStacked(home, R.id.itinerariesButton, R.id.selectionButton,
                    R.id.preferencesButton);

            assertEquals(home.getString(R.string.brand_title), text(home, R.id.brandTitle));
            assertEquals("Hello, Synthetic User", text(home, R.id.greeting));
            assertEquals("Plan Kerala your way", text(home, R.id.tagline));
            assertEquals("Explore Kerala", text(home, R.id.browseButton));
            assertEquals("My Itineraries", text(home, R.id.itinerariesTitle));
            assertEquals("My Selection", text(home, R.id.selectionTitle));
            assertEquals("Travel Preferences", text(home, R.id.preferencesTitle));
            assertEquals("4 of 20 selected", text(home, R.id.selectionCount));
            assertEquals("Synthetic User", text(home, R.id.displayName));
            assertEquals("traveller@example.com", text(home, R.id.email));
            assertEquals(View.GONE, home.findViewById(R.id.loadingGroup).getVisibility());
            assertEquals(View.GONE, home.findViewById(R.id.errorText).getVisibility());

            // Explore Kerala is the only filled (orange) button; Log out is outlined.
            MaterialButton explore = home.findViewById(R.id.browseButton);
            MaterialButton logout = home.findViewById(R.id.logoutButton);
            int orange = home.getColor(R.color.ke_tiger_orange);
            assertEquals(ThemeChecks.hex(orange), ThemeChecks.hex(defaultColor(
                    explore.getBackgroundTintList())));
            assertTrue(logout.getStrokeWidth() > 0);
            assertEquals(0, android.graphics.Color.alpha(defaultColor(
                    logout.getBackgroundTintList())));
            assertEquals(ThemeChecks.hex(home.getColor(R.color.ke_text)),
                    ThemeChecks.hex(logout.getCurrentTextColor()));

            // The count is local: the homepage asked the server for the profile only.
            for (RecordedRequest request : requests) {
                assertEquals("/api/v1/users/me", request.getUrl().encodedPath());
            }
            ThemeChecks.assertReadable(home);
            ThemeChecks.screenshot("home_loaded", home);
        }
    }

    @Test
    public void emptySelection_readsZeroOfTwenty() {
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();
            assertEquals("0 of 20 selected", text(home, R.id.selectionCount));
            assertEquals("My Selection, 0 of 20 selected",
                    home.findViewById(R.id.selectionButton).getContentDescription().toString());
        }
    }

    @Test
    public void preservedIds_keepTheirRoles() {
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();
            assertTrue(home.findViewById(R.id.panel) instanceof MaterialCardView);
            assertEquals(ThemeChecks.hex(0xFF1C1C1C), ThemeChecks.hex(defaultColor(
                    ((MaterialCardView) home.findViewById(R.id.panel)).getCardBackgroundColor())));
            assertTrue(home.findViewById(R.id.logoutButton) instanceof MaterialButton);
            assertTrue(home.findViewById(R.id.errorText) instanceof TextView);
            assertNotNull(home.findViewById(R.id.userGroup));
            // Account details sit inside the account panel.
            assertTrue(isInside(home.findViewById(R.id.userGroup), home.findViewById(R.id.panel)));
            assertTrue(isInside(home.findViewById(R.id.errorText), home.findViewById(R.id.panel)));
        }
    }

    // ------------------------------------------------------------------ 2–5: navigation

    @Test
    public void exploreKerala_opensTheSignedInDestinationList() {
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();
            onMain(() -> home.findViewById(R.id.browseButton).performClick());
            DestinationListActivity list = waitForActivity(DestinationListActivity.class);
            assertFalse(list.getIntent().getBooleanExtra(DestinationListActivity.EXTRA_GUEST, true));
            backTo(list);
        }
    }

    @Test
    public void myItineraries_opensTheSavedList() {
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();
            onMain(() -> home.findViewById(R.id.itinerariesButton).performClick());
            backTo(waitForActivity(ItineraryListActivity.class));
        }
    }

    @Test
    public void mySelection_opensTheSelection() {
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();
            onMain(() -> home.findViewById(R.id.selectionButton).performClick());
            backTo(waitForActivity(SelectionActivity.class));
        }
    }

    @Test
    public void travelPreferences_opensSettingsNotTheQuestionnaire() {
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();
            onMain(() -> home.findViewById(R.id.preferencesButton).performClick());
            PreferencesActivity settings = waitForActivity(PreferencesActivity.class);
            assertFalse(settings.getIntent().getBooleanExtra(
                    PreferencesActivity.EXTRA_QUESTIONNAIRE, true));
            backTo(settings);
        }
    }

    // ------------------------------------------------------------------ 7: count refresh

    @Test
    public void selectionCount_refreshesOnReturningToTheHomepage() {
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();
            assertEquals("0 of 20 selected", text(home, R.id.selectionCount));

            // Changed while another screen is in front.
            onMain(() -> home.findViewById(R.id.itinerariesButton).performClick());
            ItineraryListActivity away = waitForActivity(ItineraryListActivity.class);
            selection.add(1);
            selection.add(2);
            selection.add(3);
            backTo(away);
            waitUntil(() -> "3 of 20 selected".equals(text(home, R.id.selectionCount)));
            assertEquals("My Selection, 3 of 20 selected",
                    home.findViewById(R.id.selectionButton).getContentDescription().toString());

            // And back to empty.
            onMain(() -> home.findViewById(R.id.itinerariesButton).performClick());
            away = waitForActivity(ItineraryListActivity.class);
            selection.clear();
            backTo(away);
            waitUntil(() -> "0 of 20 selected".equals(text(home, R.id.selectionCount)));
        }
    }

    // ------------------------------------------------------------------ 8, 9: profile states

    @Test
    public void whileTheProfileLoads_everyEntryWorks() {
        profileGate = new CountDownLatch(1);
        // While the profile is held, the animating loading indicator can keep the main thread
        // from going idle until the app's read timeout ends the request (profile error). So
        // nothing before the release waits for idle: the homepage is started directly rather
        // than with ActivityScenario.launch, and every wait polls (bounded, no idle sync).
        startWithoutIdleWait(AccountActivity.class);
        try {
            AccountActivity home = pollForActivity(AccountActivity.class);
            pollUntil("the homepage shows the profile loading state",
                    () -> home.findViewById(R.id.loadingGroup).getVisibility() == View.VISIBLE);
            assertEquals(View.GONE, home.findViewById(R.id.userGroup).getVisibility());
            assertEquals("Welcome", text(home, R.id.greeting));
            assertEntriesEnabled(home);
            ThemeChecks.screenshotWithoutIdleWait("home_loading", home);

            onMain(() -> home.findViewById(R.id.browseButton).performClick());
            backToWithoutIdleWait(pollForActivity(DestinationListActivity.class));
            onMain(() -> home.findViewById(R.id.selectionButton).performClick());
            backToWithoutIdleWait(pollForActivity(SelectionActivity.class));
            // Both entries worked while the profile was still loading.
            pollUntil("the profile is still loading after using the entries",
                    () -> home.findViewById(R.id.loadingGroup).getVisibility() == View.VISIBLE);

            profileGate.countDown();
            pollUntil("the profile is shown once it loads",
                    () -> home.findViewById(R.id.userGroup).getVisibility() == View.VISIBLE);
            assertEquals(View.GONE, home.findViewById(R.id.loadingGroup).getVisibility());
        } finally {
            profileGate.countDown();
            finishStartedActivities();
        }
    }

    @Test
    public void afterTheProfileFails_everyEntryWorks_andRetryIsOffered() {
        profileFails = true;
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = waitForActivity(AccountActivity.class);
            waitUntil(() -> home.findViewById(R.id.errorText).getVisibility() == View.VISIBLE);
            assertEquals(View.VISIBLE, home.findViewById(R.id.retryButton).getVisibility());
            assertEquals(View.GONE, home.findViewById(R.id.userGroup).getVisibility());
            assertEquals(View.GONE, home.findViewById(R.id.loadingGroup).getVisibility());
            assertEquals("Welcome", text(home, R.id.greeting));
            assertEntriesEnabled(home);
            ThemeChecks.assertReadable(home);
            ThemeChecks.screenshot("home_error", home);

            onMain(() -> home.findViewById(R.id.itinerariesButton).performClick());
            backTo(waitForActivity(ItineraryListActivity.class));
            onMain(() -> home.findViewById(R.id.preferencesButton).performClick());
            backTo(waitForActivity(PreferencesActivity.class));

            profileFails = false;
            onMain(() -> home.findViewById(R.id.retryButton).performClick());
            waitUntil(() -> home.findViewById(R.id.userGroup).getVisibility() == View.VISIBLE);
            assertEquals(View.GONE, home.findViewById(R.id.errorText).getVisibility());
            assertEquals("Hello, Synthetic User", text(home, R.id.greeting));
        }
    }

    // ------------------------------------------------------------------ 10, 11: session

    @Test
    public void logout_endsTheSession_emptiesTheSelection_andOpensLogin() {
        selection.add(1);
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();
            onMain(() -> home.findViewById(R.id.logoutButton).performClick());

            LoginActivity login = waitForActivity(LoginActivity.class);
            assertFalse(login.getIntent().getBooleanExtra(LoginActivity.EXTRA_SESSION_EXPIRED,
                    true));
            assertNull(tokens.read());
            assertTrue(selection.getIds().isEmpty());
            waitUntil(home::isDestroyed);
            onMain(login::finish);
        }
    }

    @Test
    public void expiredSession_redirectsToLoginWithTheExpiredNotice() {
        sessionRejected = true;
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            LoginActivity login = waitForActivity(LoginActivity.class);
            assertTrue(login.getIntent().getBooleanExtra(LoginActivity.EXTRA_SESSION_EXPIRED,
                    false));
            assertNull(tokens.read());
            onMain(login::finish);
        }
    }

    @Test
    public void withoutASession_opensLogin() {
        tokens.clear();
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            LoginActivity login = waitForActivity(LoginActivity.class);
            assertFalse(login.getIntent().getBooleanExtra(LoginActivity.EXTRA_SESSION_EXPIRED,
                    true));
            for (RecordedRequest request : requests) {
                assertFalse("/api/v1/users/me".equals(request.getUrl().encodedPath()));
            }
            onMain(login::finish);
        }
    }

    // ------------------------------------------------------------------ 12: accessibility

    @Test
    public void rows_haveOneLabel_theButtonRole_andLargeTargets() {
        selection.add(1);
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();
            float density = home.getResources().getDisplayMetrics().density;

            assertRow(home, R.id.itinerariesButton, "My Itineraries, Your saved trip plans",
                    density);
            assertRow(home, R.id.selectionButton, "My Selection, 1 of 20 selected", density);
            assertRow(home, R.id.preferencesButton,
                    "Travel Preferences, Pace, day hours and favourite places", density);

            for (int id : new int[] {R.id.browseButton, R.id.logoutButton}) {
                View button = home.findViewById(id);
                assertTrue(button.getHeight() >= Math.round(48 * density));
                assertTrue(button.isFocusable());
            }
            assertTrue(home.findViewById(R.id.browseButton).getHeight()
                    >= Math.round(56 * density));

            // Headings; decorative graphics are not announced.
            boolean[] headings = new boolean[3];
            onMain(() -> {
                headings[0] = ViewCompat.isAccessibilityHeading(home.findViewById(R.id.brandTitle));
                headings[1] = ViewCompat.isAccessibilityHeading(home.findViewById(R.id.greeting));
                headings[2] = ViewCompat.isAccessibilityHeading(
                        home.findViewById(R.id.accountHeading));
            });
            assertTrue(headings[0] && headings[1] && headings[2]);
            for (View icon : imagesIn(home.findViewById(R.id.navGroup))) {
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                        icon.getImportantForAccessibility());
            }
            // The error message is announced when it appears.
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE,
                    home.findViewById(R.id.errorText).getAccessibilityLiveRegion());
        }
    }

    // ------------------------------------------------------------------ 13: 200 % text

    @Test
    public void at200PercentText_nothingClips_andEveryActionIsReachable() throws Exception {
        String fontScale = ThemeChecks.shell("settings get system font_scale").trim();
        try {
            ThemeChecks.shell("settings put system font_scale 2.0");
            selection.add(1);
            try (ActivityScenario<AccountActivity> ignored = launch()) {
                AccountActivity home = loaded();
                Configuration config = home.getResources().getConfiguration();
                assertEquals(2.0f, config.fontScale, 0.01f);
                float density = home.getResources().getDisplayMetrics().density;

                assertStacked(home, R.id.brandTitle, R.id.greeting, R.id.tagline,
                        R.id.browseButton, R.id.navGroup, R.id.panel, R.id.logoutButton);
                assertStacked(home, R.id.itinerariesButton, R.id.selectionButton,
                        R.id.preferencesButton);
                List<String> clipped = new ArrayList<>();
                onMain(() -> collectClipped(home.findViewById(R.id.root), clipped));
                assertTrue("Clipped text at 200 %: " + clipped, clipped.isEmpty());
                assertHeroPhotoCovers(home, false);
                assertHeroTextReadableOnPhoto(home);
                for (int id : new int[] {R.id.itinerariesButton, R.id.selectionButton,
                        R.id.preferencesButton}) {
                    assertTrue(home.findViewById(id).getHeight() >= Math.round(72 * density));
                }
                ThemeChecks.screenshot("home_font200_top", home);

                // Scrolls to the last action, which is then fully on screen.
                ScrollView root = home.findViewById(R.id.root);
                onMain(() -> root.fullScroll(View.FOCUS_DOWN));
                waitUntil(() -> fullyVisible(home.findViewById(R.id.logoutButton)));
                ThemeChecks.screenshot("home_font200_bottom", home);
            }
        } finally {
            ThemeChecks.shell("settings put system font_scale "
                    + (fontScale.isEmpty() || "null".equals(fontScale) ? "1.0" : fontScale));
        }
    }

    // ------------------------------------------------------------------ 15: hero photograph

    @Test
    public void heroPhoto_isDecorative_coversTheHero_andTheTextStaysReadableOnIt() {
        try (ActivityScenario<AccountActivity> ignored = launch()) {
            AccountActivity home = loaded();
            ImageView photo = home.findViewById(R.id.heroPhoto);
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, photo.getImportantForAccessibility());
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                    home.findViewById(R.id.heroWindow).getImportantForAccessibility());
            assertFalse(photo.isFocusable());
            // The hero ends above the first action; its text is inside the hero; its height is
            // the text and the photo window only (the photograph never sizes it).
            assertStacked(home, R.id.hero, R.id.browseButton);
            assertEquals(home.findViewById(R.id.heroTextScrim).getHeight()
                            + home.findViewById(R.id.heroWindow).getHeight(),
                    home.findViewById(R.id.hero).getHeight());
            assertEquals(home.findViewById(R.id.hero).getHeight(), photo.getHeight());
            for (int id : new int[] {R.id.brandTitle, R.id.greeting, R.id.tagline}) {
                assertTrue(isInside(home.findViewById(id), home.findViewById(R.id.hero)));
            }
            assertHeroPhotoCovers(home, true);
            assertHeroTextReadableOnPhoto(home);
            ThemeChecks.screenshot("home_hero", home);
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The photograph is scaled uniformly (never stretched) and covers the whole hero. With
     * {@code focusInWindow}, the houseboat focus point also lies inside the photo window. A build
     * without the git-ignored photograph shows the black fallback, which fills the view.
     */
    private static void assertHeroPhotoCovers(@NonNull Activity home, boolean focusInWindow) {
        ImageView photo = home.findViewById(R.id.heroPhoto);
        View window = home.findViewById(R.id.heroWindow);
        float[] values = new float[9];
        RectF mapped = new RectF();
        float[] focus = new float[2];
        int[] size = new int[4];
        boolean[] hasPhoto = new boolean[1];
        onMain(() -> {
            Drawable image = photo.getDrawable();
            hasPhoto[0] = image.getIntrinsicWidth() > 0 && image.getIntrinsicHeight() > 0;
            if (!hasPhoto[0]) {
                return;
            }
            Matrix matrix = photo.getImageMatrix();
            matrix.getValues(values);
            mapped.set(0, 0, image.getIntrinsicWidth(), image.getIntrinsicHeight());
            matrix.mapRect(mapped);
            focus[0] = photo.getResources().getFraction(R.fraction.home_hero_focus_x, 1, 1)
                    * image.getIntrinsicWidth();
            focus[1] = photo.getResources().getFraction(R.fraction.home_hero_focus_y, 1, 1)
                    * image.getIntrinsicHeight();
            matrix.mapPoints(focus);
            size[0] = photo.getWidth();
            size[1] = photo.getHeight();
            int[] photoAt = new int[2];
            int[] windowAt = new int[2];
            photo.getLocationInWindow(photoAt);
            window.getLocationInWindow(windowAt);
            size[2] = windowAt[1] - photoAt[1];
            size[3] = size[2] + window.getHeight();
        });
        if (!hasPhoto[0]) {
            return;
        }
        assertEquals("uniform scale", values[Matrix.MSCALE_X], values[Matrix.MSCALE_Y], 1e-4f);
        assertEquals(0f, values[Matrix.MSKEW_X], 0f);
        assertEquals(0f, values[Matrix.MSKEW_Y], 0f);
        assertTrue("photo leaves a gap: " + mapped, mapped.left <= 0.5f && mapped.top <= 0.5f
                && mapped.right >= size[0] - 0.5f && mapped.bottom >= size[1] - 0.5f);
        if (focusInWindow) {
            assertTrue("houseboat outside the photo window: y=" + focus[1] + " window "
                    + size[2] + ".." + size[3], focus[1] >= size[2] && focus[1] <= size[3]);
        }
    }

    /**
     * WCAG AA on the real pixels: the hero is drawn without its text, then every pixel under each
     * hero text (its whole box, not only the glyphs) must give at least 4.5:1 with the text's
     * colour. The theme walker cannot see a photograph, so this is the check that counts here.
     */
    private static void assertHeroTextReadableOnPhoto(@NonNull Activity home) {
        int[] ids = {R.id.brandTitle, R.id.greeting, R.id.tagline};
        List<String> problems = new ArrayList<>();
        onMain(() -> {
            View hero = home.findViewById(R.id.hero);
            Bitmap drawn = Bitmap.createBitmap(hero.getWidth(), hero.getHeight(),
                    Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(drawn);
            canvas.drawColor(ThemeChecks.BLACK); // the page behind the hero
            for (int id : ids) {
                home.findViewById(id).setVisibility(View.INVISIBLE);
            }
            try {
                hero.draw(canvas);
            } finally {
                for (int id : ids) {
                    home.findViewById(id).setVisibility(View.VISIBLE);
                }
            }
            int[] heroAt = new int[2];
            hero.getLocationInWindow(heroAt);
            for (int id : ids) {
                TextView text = home.findViewById(id);
                int[] at = new int[2];
                text.getLocationInWindow(at);
                int left = Math.max(0, at[0] - heroAt[0]);
                int top = Math.max(0, at[1] - heroAt[1]);
                int right = Math.min(drawn.getWidth(), at[0] - heroAt[0] + text.getWidth());
                int bottom = Math.min(drawn.getHeight(), at[1] - heroAt[1] + text.getHeight());
                int colour = text.getCurrentTextColor();
                double worst = Double.MAX_VALUE;
                int worstPixel = 0;
                for (int y = top; y < bottom; y++) {
                    for (int x = left; x < right; x++) {
                        int pixel = drawn.getPixel(x, y);
                        double ratio = ThemeChecks.contrast(colour, pixel);
                        if (ratio < worst) {
                            worst = ratio;
                            worstPixel = pixel;
                        }
                    }
                }
                if (worst < ThemeChecks.TEXT_MIN) {
                    problems.add(home.getResources().getResourceEntryName(id) + " "
                            + ThemeChecks.hex(colour) + " on " + ThemeChecks.hex(worstPixel)
                            + " = " + String.format(java.util.Locale.ROOT, "%.2f", worst));
                }
            }
            drawn.recycle();
        });
        assertTrue("Hero text below 4.5:1 on the photograph: " + problems, problems.isEmpty());
    }


    private static ActivityScenario<AccountActivity> launch() {
        return ActivityScenario.launch(AccountActivity.class);
    }

    private static AccountActivity loaded() {
        AccountActivity home = waitForActivity(AccountActivity.class);
        waitUntil(() -> home.findViewById(R.id.userGroup).getVisibility() == View.VISIBLE);
        return home;
    }

    /** Back from {@code screen} (the system Back path), then wait for the homepage. */
    private static void backTo(@NonNull Activity screen) {
        onMain(() -> ((androidx.activity.ComponentActivity) screen)
                .getOnBackPressedDispatcher().onBackPressed());
        waitForActivity(AccountActivity.class);
        waitUntil(screen::isDestroyed);
    }

    private static void assertEntriesEnabled(@NonNull Activity home) {
        for (int id : new int[] {R.id.browseButton, R.id.itinerariesButton,
                R.id.selectionButton, R.id.preferencesButton}) {
            View entry = home.findViewById(id);
            assertTrue(entry.isEnabled());
            assertTrue(entry.isClickable());
            assertTrue(entry.isShown());
        }
    }

    private static void assertRow(@NonNull Activity home, int id, @NonNull String label,
                                  float density) {
        View row = home.findViewById(id);
        assertTrue(row.getHeight() >= Math.round(72 * density));
        assertTrue(row.isClickable());
        assertTrue(row.isFocusable());
        assertEquals(label, row.getContentDescription().toString());
        String[] className = new String[1];
        onMain(() -> {
            AccessibilityNodeInfo info = row.createAccessibilityNodeInfo();
            className[0] = String.valueOf(info.getClassName());
        });
        assertEquals(Button.class.getName(), className[0]);
    }

    /** Each view's top is at or below the previous view's bottom (window coordinates). */
    private static void assertStacked(@NonNull Activity activity, int... ids) {
        int previousBottom = Integer.MIN_VALUE;
        for (int id : ids) {
            View view = activity.findViewById(id);
            int[] at = new int[2];
            view.getLocationInWindow(at);
            assertTrue(activity.getResources().getResourceEntryName(id) + " overlaps the view "
                    + "above it", at[1] >= previousBottom);
            assertTrue(view.getHeight() > 0);
            previousBottom = at[1] + view.getHeight();
        }
    }

    /** Shown text views whose text is ellipsized or taller than the view. */
    private static void collectClipped(@NonNull View view, @NonNull List<String> out) {
        if (!view.isShown()) {
            return;
        }
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            Layout layout = text.getLayout();
            if (layout != null && text.getText().length() > 0) {
                int available = text.getHeight() - text.getCompoundPaddingTop()
                        - text.getCompoundPaddingBottom();
                boolean ellipsized = false;
                for (int line = 0; line < layout.getLineCount(); line++) {
                    ellipsized |= layout.getEllipsisCount(line) > 0;
                }
                if (ellipsized || layout.getHeight() > available) {
                    out.add(text.getText().toString());
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectClipped(group.getChildAt(i), out);
            }
        }
    }

    private static List<View> imagesIn(@NonNull View view) {
        List<View> found = new ArrayList<>();
        if (view instanceof android.widget.ImageView) {
            found.add(view);
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                found.addAll(imagesIn(group.getChildAt(i)));
            }
        }
        return found;
    }

    private static boolean fullyVisible(@NonNull View view) {
        Rect visible = new Rect();
        return view.getGlobalVisibleRect(visible) && visible.height() == view.getHeight()
                && visible.width() == view.getWidth();
    }

    private static boolean isInside(@NonNull View child, @NonNull View ancestor) {
        for (android.view.ViewParent p = child.getParent(); p != null; p = p.getParent()) {
            if (p == ancestor) {
                return true;
            }
        }
        return false;
    }

    private static int defaultColor(@Nullable ColorStateList list) {
        assertNotNull(list);
        return list.getDefaultColor();
    }

    private static String text(@NonNull Activity activity, int id) {
        return ((TextView) activity.findViewById(id)).getText().toString();
    }

    private static void grantLocalNetwork() {
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(
                    InstrumentationRegistry.getInstrumentation().getTargetContext().getPackageName(),
                    "android.permission.ACCESS_LOCAL_NETWORK");
        }
    }

    @SuppressWarnings("unchecked")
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

    /** Polls {@code condition} on the main thread until it holds or the timeout fails the test. */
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
        throw new AssertionError("Condition not met within " + TIMEOUT_MS + " ms");
    }

    private static void onMain(@NonNull Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    // ---------------------------------------------------- waits that never wait for idle

    /** Starts {@code type} as ActivityScenario.launch would, without waiting for idle. */
    private static void startWithoutIdleWait(@NonNull Class<? extends Activity> type) {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        context.startActivity(Intent.makeMainActivity(new ComponentName(context, type))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    /**
     * Polls {@code condition} on the main thread every 50 ms, without waiting for the main
     * thread to go idle, until it holds; fails naming {@code what} after {@link #TIMEOUT_MS}.
     * Each check is itself bounded by the remaining time, so this never hangs.
     */
    private static void pollUntil(@NonNull String what, @NonNull BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (true) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining > 0 && checkOnMain(condition, remaining)) {
                return;
            }
            if (System.currentTimeMillis() >= deadline) {
                throw new AssertionError("Not met within " + TIMEOUT_MS
                        + " ms (polled without waiting for idle): " + what);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting until: " + what);
            }
        }
    }

    /** Runs {@code condition} on the main thread; false if it does not finish in time. */
    private static boolean checkOnMain(@NonNull BooleanSupplier condition, long timeoutMs) {
        FutureTask<Boolean> check = new FutureTask<>(condition::getAsBoolean);
        new Handler(Looper.getMainLooper()).post(check);
        try {
            return check.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            check.cancel(false);
            return false;
        } catch (ExecutionException e) {
            throw new AssertionError("Condition threw on the main thread", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** The resumed activity of {@code type}, polled without waiting for idle. */
    @SuppressWarnings("unchecked")
    @NonNull
    private static <T extends Activity> T pollForActivity(@NonNull Class<T> type) {
        Object[] found = new Object[1];
        pollUntil("a resumed " + type.getSimpleName(), () -> {
            found[0] = null;
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)) {
                if (type.isInstance(activity)) {
                    found[0] = activity;
                }
            }
            return found[0] != null;
        });
        return (T) found[0];
    }

    /** {@link #backTo} without waiting for idle. */
    private static void backToWithoutIdleWait(@NonNull Activity screen) {
        onMain(() -> ((androidx.activity.ComponentActivity) screen)
                .getOnBackPressedDispatcher().onBackPressed());
        pollForActivity(AccountActivity.class);
        pollUntil(screen.getClass().getSimpleName() + " is destroyed after Back",
                screen::isDestroyed);
    }

    /**
     * Finishes the activities a test started without ActivityScenario and waits (best effort,
     * bounded) until none is left.
     */
    private static void finishStartedActivities() {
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
                        alive[0] = true;
                        activity.finish();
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
