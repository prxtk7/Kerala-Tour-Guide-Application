package com.keralaexplorer.app.ui.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.ParcelFileDescriptor;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.textfield.TextInputLayout;
import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.network.LoopbackSocketFactoryAccess;
import com.keralaexplorer.app.ui.account.AccountActivity;
import com.keralaexplorer.app.ui.auth.LoginActivity;
import com.keralaexplorer.app.ui.auth.RegisterActivity;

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
import java.util.List;
import java.util.function.BooleanSupplier;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.HttpUrl;

/**
 * Phase 2 design system on the device: the AMOLED black + tiger orange Material 3 roles, their
 * contrast, and the login, registration and account screens staying dark in both system light
 * and dark modes, with light system-bar icons. MockWebServer only; the account is synthetic.
 */
@RunWith(AndroidJUnit4.class)
public class ThemeInstrumentedTest {

    private static final long TIMEOUT_MS = 15_000;

    private static final String USER = "{\"id\":17,\"email\":\"traveller@example.com\","
            + "\"display_name\":\"Synthetic User\",\"questionnaire_completed\":true,"
            + "\"created_at\":\"2027-01-02T10:00:00Z\"}";

    // Palette tokens (res/values/colors.xml).
    private static final int BLACK = 0xFF000000;
    private static final int SURFACE = 0xFF121212;
    private static final int SURFACE_2 = 0xFF1C1C1C;
    private static final int SURFACE_3 = 0xFF262626;
    private static final int SURFACE_4 = 0xFF2E2E2E;
    private static final int ORANGE = 0xFFFF8C00;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int TEXT_SECONDARY = 0xFFE0E0E0;
    private static final int TEXT_MUTED = 0xFFA0A0A0;
    private static final int DIVIDER = 0xFF292929;

    private volatile boolean accountFails;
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
                if ("/api/v1/users/me".equals(request.getUrl().encodedPath())) {
                    return accountFails ? json(503, "{\"error\":{\"code\":\"SERVICE_UNAVAILABLE\","
                            + "\"message\":\"m\",\"details\":[],\"request_id\":\"r\"}}")
                            : json(200, USER);
                }
                return json(404, "{\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"m\","
                        + "\"details\":[],\"request_id\":\"r\"}}");
            }
        });
        server.start(InetAddress.getLoopbackAddress(), 0);
        String baseUrl = new HttpUrl.Builder().scheme("http").host("10.0.2.2")
                .port(server.getPort()).encodedPath("/api/v1/").build().toString();
        original = AppContainer.get();
        AppContainer.replaceForTesting(new AppContainer(tokens, baseUrl, ApiClient.newClientBuilder()
                .socketFactory(LoopbackSocketFactoryAccess.create(server.getPort()))
                .build()));
        grantLocalNetwork();
    }

    @After
    public void tearDown() {
        AppContainer.replaceForTesting(original);
        server.close();
    }

    // ------------------------------------------------------------------ roles

    @Test
    public void appTheme_mapsEveryMaterialRole_toThePalette() {
        Context theme = appTheme();
        assertRole(theme, androidx.appcompat.R.attr.colorPrimary, "colorPrimary", ORANGE);
        assertRole(theme, com.google.android.material.R.attr.colorOnPrimary, "colorOnPrimary",
                BLACK);
        assertRole(theme, android.R.attr.colorBackground, "colorBackground", BLACK);
        assertRole(theme, com.google.android.material.R.attr.colorOnBackground,
                "colorOnBackground", WHITE);
        assertRole(theme, com.google.android.material.R.attr.colorSurface, "colorSurface",
                SURFACE);
        assertRole(theme, com.google.android.material.R.attr.colorOnSurface, "colorOnSurface",
                WHITE);
        assertRole(theme, com.google.android.material.R.attr.colorSurfaceVariant,
                "colorSurfaceVariant", SURFACE_3);
        assertRole(theme, com.google.android.material.R.attr.colorOnSurfaceVariant,
                "colorOnSurfaceVariant", TEXT_SECONDARY);
        assertRole(theme, com.google.android.material.R.attr.colorSurfaceContainerLowest,
                "colorSurfaceContainerLowest", BLACK);
        assertRole(theme, com.google.android.material.R.attr.colorSurfaceContainerLow,
                "colorSurfaceContainerLow", SURFACE);
        assertRole(theme, com.google.android.material.R.attr.colorSurfaceContainer,
                "colorSurfaceContainer", SURFACE_2);
        assertRole(theme, com.google.android.material.R.attr.colorSurfaceContainerHigh,
                "colorSurfaceContainerHigh", SURFACE_3);
        assertRole(theme, com.google.android.material.R.attr.colorSurfaceContainerHighest,
                "colorSurfaceContainerHighest", SURFACE_4);
        assertRole(theme, com.google.android.material.R.attr.colorOutlineVariant,
                "colorOutlineVariant", DIVIDER);
        assertEquals(ThemeChecks.hex(WHITE), ThemeChecks.hex(
                textColor(theme, android.R.attr.textColorPrimary)));
        assertEquals(ThemeChecks.hex(TEXT_SECONDARY), ThemeChecks.hex(
                textColor(theme, android.R.attr.textColorSecondary)));
        assertEquals(ThemeChecks.hex(TEXT_MUTED), ThemeChecks.hex(
                textColor(theme, android.R.attr.textColorHint)));

        assertFalse("isLightTheme", ThemeChecks.isLightTheme(theme));
        assertFalse("windowLightStatusBar",
                ThemeChecks.themeBoolean(theme, android.R.attr.windowLightStatusBar));
        assertFalse("windowLightNavigationBar",
                ThemeChecks.themeBoolean(theme, android.R.attr.windowLightNavigationBar));
        assertFalse("elevationOverlayEnabled", ThemeChecks.themeBoolean(theme,
                com.google.android.material.R.attr.elevationOverlayEnabled));
    }

    @Test
    public void appTheme_hasNoMaterialPurple_andErrorIsNotOrange() {
        Context theme = appTheme();
        int[] roles = {
                androidx.appcompat.R.attr.colorPrimary,
                com.google.android.material.R.attr.colorPrimaryContainer,
                com.google.android.material.R.attr.colorPrimaryInverse,
                com.google.android.material.R.attr.colorSecondary,
                com.google.android.material.R.attr.colorSecondaryContainer,
                com.google.android.material.R.attr.colorTertiary,
                com.google.android.material.R.attr.colorTertiaryContainer,
                com.google.android.material.R.attr.colorSurface,
                com.google.android.material.R.attr.colorSurfaceContainer,
                com.google.android.material.R.attr.colorSurfaceContainerHigh,
                com.google.android.material.R.attr.colorSurfaceVariant,
                com.google.android.material.R.attr.colorOutline,
        };
        for (int attr : roles) {
            int color = MaterialColors.getColor(theme, attr, "role");
            float[] hsl = new float[3];
            ColorUtils.colorToHSL(color, hsl);
            // Material 3's baseline purple sits around 260–290°; nothing here may be violet.
            boolean violet = hsl[1] > 0.15f && hsl[0] >= 240f && hsl[0] <= 320f;
            assertFalse(theme.getResources().getResourceEntryName(attr) + " is purple "
                    + ThemeChecks.hex(color), violet);
        }

        int error = MaterialColors.getColor(theme, androidx.appcompat.R.attr.colorError, "error");
        int primary = MaterialColors.getColor(theme, androidx.appcompat.R.attr.colorPrimary, "p");
        assertNotEquals(primary, error);
        float[] hsl = new float[3];
        ColorUtils.colorToHSL(error, hsl);
        // Red, not orange: tiger orange is ~33°.
        assertTrue("error hue " + hsl[0], hsl[0] <= 10f || hsl[0] >= 350f);

        int success = ContextCompat.getColor(theme, R.color.ke_success);
        int warning = ContextCompat.getColor(theme, R.color.ke_warning);
        assertNotEquals(primary, success);
        assertNotEquals(primary, warning);
        assertNotEquals(error, warning);
        assertNotEquals(error, success);
    }

    @Test
    public void appTheme_rolePairs_meetWcagContrast() {
        Context theme = appTheme();
        int[] surfaces = {
                android.R.attr.colorBackground,
                com.google.android.material.R.attr.colorSurface,
                com.google.android.material.R.attr.colorSurfaceVariant,
                com.google.android.material.R.attr.colorSurfaceContainerLowest,
                com.google.android.material.R.attr.colorSurfaceContainerLow,
                com.google.android.material.R.attr.colorSurfaceContainer,
                com.google.android.material.R.attr.colorSurfaceContainerHigh,
                com.google.android.material.R.attr.colorSurfaceContainerHighest,
                com.google.android.material.R.attr.colorSurfaceBright,
                com.google.android.material.R.attr.colorSurfaceDim,
        };
        int[] textOnSurfaces = {
                com.google.android.material.R.attr.colorOnSurface,
                com.google.android.material.R.attr.colorOnSurfaceVariant,
                com.google.android.material.R.attr.colorOnBackground,
                androidx.appcompat.R.attr.colorPrimary,
                androidx.appcompat.R.attr.colorError,
                com.google.android.material.R.attr.colorSecondary,
                com.google.android.material.R.attr.colorTertiary,
        };
        for (int bg : surfaces) {
            int background = role(theme, bg);
            for (int fg : textOnSurfaces) {
                assertContrast(theme, fg, role(theme, fg), bg, background, ThemeChecks.TEXT_MIN);
            }
            assertContrast(theme, android.R.attr.textColorHint,
                    textColor(theme, android.R.attr.textColorHint), bg, background,
                    ThemeChecks.TEXT_MIN);
            // Text-field and outlined-button borders are non-text UI: 3:1.
            assertContrast(theme, com.google.android.material.R.attr.colorOutline,
                    role(theme, com.google.android.material.R.attr.colorOutline), bg, background,
                    ThemeChecks.LARGE_TEXT_MIN);
            for (int semantic : new int[] {R.color.ke_success, R.color.ke_warning}) {
                double ratio = ThemeChecks.contrast(ContextCompat.getColor(theme, semantic),
                        background);
                assertTrue(theme.getResources().getResourceEntryName(semantic) + " on "
                        + name(theme, bg) + " = " + ratio, ratio >= ThemeChecks.TEXT_MIN);
            }
        }

        int m = 0;
        int[][] pairs = {
                {com.google.android.material.R.attr.colorOnPrimary,
                        androidx.appcompat.R.attr.colorPrimary},
                {com.google.android.material.R.attr.colorOnPrimaryContainer,
                        com.google.android.material.R.attr.colorPrimaryContainer},
                {com.google.android.material.R.attr.colorOnSecondary,
                        com.google.android.material.R.attr.colorSecondary},
                {com.google.android.material.R.attr.colorOnSecondaryContainer,
                        com.google.android.material.R.attr.colorSecondaryContainer},
                {com.google.android.material.R.attr.colorOnTertiary,
                        com.google.android.material.R.attr.colorTertiary},
                {com.google.android.material.R.attr.colorOnTertiaryContainer,
                        com.google.android.material.R.attr.colorTertiaryContainer},
                {com.google.android.material.R.attr.colorOnError,
                        androidx.appcompat.R.attr.colorError},
                {com.google.android.material.R.attr.colorOnErrorContainer,
                        com.google.android.material.R.attr.colorErrorContainer},
                {com.google.android.material.R.attr.colorOnSurfaceInverse,
                        com.google.android.material.R.attr.colorSurfaceInverse},
                {com.google.android.material.R.attr.colorPrimaryInverse,
                        com.google.android.material.R.attr.colorSurfaceInverse},
                {com.google.android.material.R.attr.colorOnPrimaryFixed,
                        com.google.android.material.R.attr.colorPrimaryFixed},
                {com.google.android.material.R.attr.colorOnPrimaryFixed,
                        com.google.android.material.R.attr.colorPrimaryFixedDim},
                {com.google.android.material.R.attr.colorOnPrimaryFixedVariant,
                        com.google.android.material.R.attr.colorPrimaryFixed},
                {com.google.android.material.R.attr.colorOnPrimaryFixedVariant,
                        com.google.android.material.R.attr.colorPrimaryFixedDim},
                {com.google.android.material.R.attr.colorOnSecondaryFixed,
                        com.google.android.material.R.attr.colorSecondaryFixed},
                {com.google.android.material.R.attr.colorOnSecondaryFixed,
                        com.google.android.material.R.attr.colorSecondaryFixedDim},
                {com.google.android.material.R.attr.colorOnSecondaryFixedVariant,
                        com.google.android.material.R.attr.colorSecondaryFixed},
                {com.google.android.material.R.attr.colorOnSecondaryFixedVariant,
                        com.google.android.material.R.attr.colorSecondaryFixedDim},
                {com.google.android.material.R.attr.colorOnTertiaryFixed,
                        com.google.android.material.R.attr.colorTertiaryFixed},
                {com.google.android.material.R.attr.colorOnTertiaryFixed,
                        com.google.android.material.R.attr.colorTertiaryFixedDim},
                {com.google.android.material.R.attr.colorOnTertiaryFixedVariant,
                        com.google.android.material.R.attr.colorTertiaryFixed},
                {com.google.android.material.R.attr.colorOnTertiaryFixedVariant,
                        com.google.android.material.R.attr.colorTertiaryFixedDim},
        };
        for (int[] pair : pairs) {
            assertContrast(theme, pair[0], role(theme, pair[0]), pair[1], role(theme, pair[1]),
                    ThemeChecks.TEXT_MIN);
            m++;
        }
        assertEquals(22, m);
        // White on tiger orange fails (2.3:1): the theme must not use it.
        assertTrue(ThemeChecks.contrast(WHITE, ORANGE) < ThemeChecks.TEXT_MIN);
        assertEquals(ThemeChecks.hex(BLACK), ThemeChecks.hex(
                role(theme, com.google.android.material.R.attr.colorOnPrimary)));
    }

    // ------------------------------------------------------------------ screens

    @Test
    public void authScreens_stayDark_inSystemLightAndDarkModes() throws Exception {
        String night = shell("cmd uimode night");
        try {
            for (String mode : new String[] {"no", "yes"}) {
                shell("cmd uimode night " + mode);
                checkLoginAndRegister(mode);
            }
        } finally {
            shell("cmd uimode night " + (night.contains("yes") ? "yes" : "no"));
        }
    }

    @Test
    public void account_andItsErrorState_stayDarkAndReadable_inBothSystemModes() throws Exception {
        tokens.save(new StoredTokens("access-1", "refresh-1"));
        String night = shell("cmd uimode night");
        try {
            for (String mode : new String[] {"no", "yes"}) {
                shell("cmd uimode night " + mode);
                accountFails = false;
                try (ActivityScenario<AccountActivity> ignored =
                             ActivityScenario.launch(AccountActivity.class)) {
                    AccountActivity account = waitForActivity(AccountActivity.class);
                    waitUntil(() -> account.findViewById(R.id.userGroup).isShown());
                    assertSystemMode(account, mode);
                    ThemeChecks.assertDarkWindow(account);
                    assertPanel(account, R.id.panel);
                    ThemeChecks.assertReadable(account);
                    ThemeChecks.screenshot("account_" + mode, account);
                }
                accountFails = true;
                try (ActivityScenario<AccountActivity> ignored =
                             ActivityScenario.launch(AccountActivity.class)) {
                    AccountActivity account = waitForActivity(AccountActivity.class);
                    waitUntil(() -> account.findViewById(R.id.errorText).isShown());
                    ThemeChecks.assertDarkWindow(account);
                    ThemeChecks.assertReadable(account);
                    ThemeChecks.screenshot("account_error_" + mode, account);
                }
            }
        } finally {
            shell("cmd uimode night " + (night.contains("yes") ? "yes" : "no"));
        }
    }

    private void checkLoginAndRegister(@NonNull String mode) {
        try (ActivityScenario<LoginActivity> ignored = ActivityScenario.launch(LoginActivity.class)) {
            LoginActivity login = waitForActivity(LoginActivity.class);
            waitUntil(() -> login.findViewById(R.id.loginButton).isShown());
            assertSystemMode(login, mode);
            ThemeChecks.assertDarkWindow(login);
            assertPanel(login, R.id.panel);
            ThemeChecks.assertReadable(login);
            assertLoginPhoto(login);
            ThemeChecks.screenshot("login_" + mode, login);

            // Field errors: empty email and password.
            onMain(() -> login.findViewById(R.id.loginButton).performClick());
            waitUntil(() -> ((TextInputLayout) login.findViewById(R.id.emailLayout))
                    .getError() != null);
            assertErrorColour(login, R.id.emailLayout);
            ThemeChecks.assertReadable(login);
            ThemeChecks.screenshot("login_errors_" + mode, login);

            onMain(() -> login.findViewById(R.id.createAccountButton).performClick());
            RegisterActivity register = waitForActivity(RegisterActivity.class);
            waitUntil(() -> register.findViewById(R.id.registerButton).isShown());
            ThemeChecks.assertDarkWindow(register);
            assertPanel(register, R.id.panel);
            ThemeChecks.assertReadable(register);
            ThemeChecks.screenshot("register_" + mode, register);
            onMain(() -> register.findViewById(R.id.registerButton).performClick());
            waitUntil(() -> ((TextInputLayout) register.findViewById(R.id.emailLayout))
                    .getError() != null);
            assertErrorColour(register, R.id.emailLayout);
            ThemeChecks.assertReadable(register);
            ThemeChecks.screenshot("register_errors_" + mode, register);
            onMain(register::finish);
            waitForActivity(LoginActivity.class);
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The login screen shows the owner's background photograph (the same resource in debug and
     * release builds): the photo fills the window, it is the configuration's derivative and not a
     * plain colour, and every text outside the opaque panel keeps WCAG AA (4.5:1) against the
     * real photo and scrim pixels under its whole box. The theme walker cannot see a photograph,
     * so this is the check that counts for those texts.
     */
    private static void assertLoginPhoto(@NonNull LoginActivity login) {
        int[] ids = {R.id.brandTitle, R.id.brandTagline, R.id.serverStatusButton};
        List<String> problems = new ArrayList<>();
        int[] photoSize = new int[4];
        int[] expectedSize = new int[2];
        boolean[] isBitmap = new boolean[1];
        int[] distinct = new int[1];
        onMain(() -> {
            ImageView photo = login.findViewById(R.id.backgroundPhoto);
            View scrim = login.findViewById(R.id.backgroundScrim);
            View window = login.getWindow().getDecorView();
            Drawable shown = photo.getDrawable();
            Drawable expected = ContextCompat.getDrawable(login, R.drawable.login_background_photo);
            isBitmap[0] = shown instanceof BitmapDrawable && photo.isShown();
            photoSize[0] = photo.getWidth();
            photoSize[1] = photo.getHeight();
            photoSize[2] = window.getWidth();
            photoSize[3] = window.getHeight();
            if (shown != null && expected != null) {
                expectedSize[0] = expected.getIntrinsicWidth() - shown.getIntrinsicWidth();
                expectedSize[1] = expected.getIntrinsicHeight() - shown.getIntrinsicHeight();
            }

            View root = (View) photo.getParent();
            Bitmap drawn = Bitmap.createBitmap(root.getWidth(), root.getHeight(),
                    Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(drawn);
            canvas.drawColor(ThemeChecks.BLACK);
            photo.draw(canvas);
            scrim.draw(canvas);
            java.util.Set<Integer> colours = new java.util.HashSet<>();
            for (int y = 0; y < drawn.getHeight(); y += 16) {
                for (int x = 0; x < drawn.getWidth(); x += 16) {
                    colours.add(drawn.getPixel(x, y));
                }
            }
            distinct[0] = colours.size();

            int[] rootAt = new int[2];
            root.getLocationInWindow(rootAt);
            for (int id : ids) {
                TextView text = login.findViewById(id);
                if (!text.isShown()) {
                    continue; // landscape: the brand is inside the opaque panel
                }
                int[] at = new int[2];
                text.getLocationInWindow(at);
                int left = Math.max(0, at[0] - rootAt[0]);
                int top = Math.max(0, at[1] - rootAt[1]);
                int right = Math.min(drawn.getWidth(), left + text.getWidth());
                int bottom = Math.min(drawn.getHeight(), top + text.getHeight());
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
                    problems.add(login.getResources().getResourceEntryName(id) + " "
                            + ThemeChecks.hex(colour) + " on " + ThemeChecks.hex(worstPixel)
                            + " = " + String.format(java.util.Locale.ROOT, "%.2f", worst));
                }
            }
            drawn.recycle();
        });
        assertTrue("login background is not the photograph", isBitmap[0]);
        assertEquals("login photo is not this configuration's derivative", 0,
                Math.abs(expectedSize[0]) + Math.abs(expectedSize[1]));
        assertEquals("login photo width vs window", photoSize[2], photoSize[0]);
        assertEquals("login photo height vs window", photoSize[3], photoSize[1]);
        assertTrue("login background is a plain colour (" + distinct[0] + " colours)",
                distinct[0] > 100);
        assertTrue("Login text below 4.5:1 on the photograph: " + problems, problems.isEmpty());
    }

    /** The system mode really changed, yet the screen is drawn dark (checked by the caller). */
    private static void assertSystemMode(@NonNull Activity activity, @NonNull String mode) {
        int night = activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        assertEquals("system mode " + mode, "yes".equals(mode)
                ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO, night);
    }

    /** Auth panels: the secondary surface, distinct from the black screen around them. */
    private static void assertPanel(@NonNull Activity activity, int id) {
        int[] fill = new int[1];
        onMain(() -> {
            MaterialCardView panel = activity.findViewById(id);
            ColorStateList colors = panel.getCardBackgroundColor();
            fill[0] = colors.getColorForState(panel.getDrawableState(), colors.getDefaultColor());
        });
        assertEquals(activity.getClass().getSimpleName() + " panel", ThemeChecks.hex(SURFACE_2),
                ThemeChecks.hex(fill[0]));
    }

    /** Field errors use the theme's red error colour, never the orange accent. */
    private static void assertErrorColour(@NonNull Activity activity, int layoutId) {
        int[] colors = new int[2];
        onMain(() -> {
            TextInputLayout layout = activity.findViewById(layoutId);
            colors[0] = layout.getErrorCurrentTextColors();
            colors[1] = MaterialColors.getColor(layout, androidx.appcompat.R.attr.colorError);
        });
        assertEquals(ThemeChecks.hex(colors[1]), ThemeChecks.hex(colors[0]));
        assertNotEquals(ThemeChecks.hex(ORANGE), ThemeChecks.hex(colors[0]));
    }

    @NonNull
    private static Context appTheme() {
        return new ContextThemeWrapper(
                InstrumentationRegistry.getInstrumentation().getTargetContext(),
                R.style.Theme_KeralaExplorer);
    }

    private static void assertRole(@NonNull Context theme, int attr, @NonNull String name,
                                   @ColorInt int expected) {
        assertEquals(name, ThemeChecks.hex(expected), ThemeChecks.hex(role(theme, attr)));
    }

    @ColorInt
    private static int role(@NonNull Context theme, int attr) {
        return MaterialColors.getColor(theme, attr, "unresolved role");
    }

    /** The default (enabled) colour of a theme text-colour attribute. */
    @ColorInt
    private static int textColor(@NonNull Context theme, int attr) {
        TypedArray a = theme.obtainStyledAttributes(new int[] {attr});
        try {
            ColorStateList colors = a.getColorStateList(0);
            if (colors == null) {
                fail("no colour for " + name(theme, attr));
            }
            return colors.getDefaultColor();
        } finally {
            a.recycle();
        }
    }

    private static void assertContrast(@NonNull Context theme, int fgAttr, @ColorInt int fg,
                                       int bgAttr, @ColorInt int bg, double min) {
        double ratio = ThemeChecks.contrast(fg, bg);
        assertTrue(String.format("%s %s on %s %s = %.2f < %.1f", name(theme, fgAttr),
                ThemeChecks.hex(fg), name(theme, bgAttr), ThemeChecks.hex(bg), ratio, min),
                ratio >= min);
    }

    @NonNull
    private static String name(@NonNull Context theme, int attr) {
        try {
            return theme.getResources().getResourceEntryName(attr);
        } catch (RuntimeException e) {
            return Integer.toHexString(attr);
        }
    }

    private static void grantLocalNetwork() {
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
            InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(
                    target.getPackageName(), "android.permission.ACCESS_LOCAL_NETWORK");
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

    @SuppressWarnings("unchecked")
    @NonNull
    private static <T extends Activity> T waitForActivity(@NonNull Class<T> type) {
        Object[] found = new Object[1];
        waitUntil(() -> {
            onMain(() -> {
                found[0] = null;
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)) {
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
