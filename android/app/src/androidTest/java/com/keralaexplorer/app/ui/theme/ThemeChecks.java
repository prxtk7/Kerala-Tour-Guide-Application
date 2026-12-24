package com.keralaexplorer.app.ui.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.shape.MaterialShapeDrawable;
import com.google.android.material.textfield.TextInputLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Phase 2 theme checks shared by the instrumented tests: every visible, enabled text is
 * readable against what is actually behind it, windows are black and dark, and the system-bar
 * icons are light. Optional screenshots for a visual review (instrumentation argument
 * {@code themeShots=true}) go to the app's external files directory, {@code theme-shots/}.
 */
public final class ThemeChecks {

    /** WCAG 2.x AA: 4.5:1 for normal text, 3:1 for large text and for non-text UI. */
    public static final double TEXT_MIN = 4.5;
    public static final double LARGE_TEXT_MIN = 3.0;

    @ColorInt
    public static final int BLACK = 0xFF000000;

    private ThemeChecks() {
    }

    /** How long fades (helper text giving way to an error, snackbars) may take to settle. */
    private static final long SETTLE_MS = 3_000;

    /**
     * Asserts that every visible, enabled text in {@code root} meets WCAG AA contrast against
     * its effective background (read on the main thread). The check repeats until it passes or
     * {@link #SETTLE_MS} has gone by, so a text caught mid-fade does not fail it but a text that
     * stays unreadable does. Returns how many texts were checked.
     */
    public static int assertReadable(@NonNull String screen, @NonNull View root) {
        List<String> problems = new ArrayList<>();
        int[] checked = new int[1];
        long deadline = System.currentTimeMillis() + SETTLE_MS;
        while (true) {
            problems.clear();
            checked[0] = 0;
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            onMain(() -> {
                @ColorInt int base = windowColor(root);
                walk(root, base, problems, checked);
            });
            if (problems.isEmpty() || System.currentTimeMillis() >= deadline) {
                break;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        assertTrue(screen + ": unreadable text " + problems, problems.isEmpty());
        assertTrue(screen + ": no text was checked", checked[0] > 0);
        return checked[0];
    }

    /** {@link #assertReadable(String, View)} for an activity's whole window. */
    public static int assertReadable(@NonNull Activity activity) {
        return assertReadable(activity.getClass().getSimpleName(),
                activity.getWindow().getDecorView());
    }

    /** {@link #assertReadable(String, View)} for a dialog's whole window. */
    public static int assertReadable(@NonNull String screen, @NonNull Dialog dialog) {
        Window window = dialog.getWindow();
        assertTrue(screen + ": dialog has no window", window != null);
        return assertReadable(screen, window.getDecorView());
    }

    /**
     * The activity is drawn dark whatever the system mode: its theme is not light, its window
     * and content are AMOLED black, and the status and navigation bars use light icons.
     */
    public static void assertDarkWindow(@NonNull Activity activity) {
        String name = activity.getClass().getSimpleName();
        boolean[] flags = new boolean[3];
        int[] colors = new int[2];
        int[] appearance = {-1};
        // Read on the main thread, assert on the test thread (a failed assertion on the main
        // thread would crash the app instead of failing the test).
        onMain(() -> {
            flags[0] = isLightTheme(activity);
            flags[1] = themeBoolean(activity, android.R.attr.windowLightStatusBar);
            flags[2] = themeBoolean(activity, android.R.attr.windowLightNavigationBar);
            colors[0] = windowColor(activity.getWindow().getDecorView());
            ViewGroup content = activity.findViewById(android.R.id.content);
            View root = content.getChildCount() > 0 ? content.getChildAt(0) : content;
            colors[1] = behind(root, colors[0]);
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController controller = activity.getWindow().getInsetsController();
                appearance[0] = controller == null ? -1 : controller.getSystemBarsAppearance();
            }
        });
        assertFalse(name + ": isLightTheme", flags[0]);
        assertFalse(name + ": windowLightStatusBar", flags[1]);
        assertFalse(name + ": windowLightNavigationBar", flags[2]);
        assertEquals(name + ": window background", hex(BLACK), hex(colors[0]));
        assertEquals(name + ": screen background", hex(BLACK), hex(colors[1]));
        if (Build.VERSION.SDK_INT >= 30) {
            assertTrue(name + ": no insets controller", appearance[0] != -1);
            assertEquals(name + ": light status-bar icons expected", 0,
                    appearance[0] & WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            assertEquals(name + ": light navigation-bar icons expected", 0,
                    appearance[0] & WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        }
    }

    public static boolean isLightTheme(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= 29 && themeBoolean(context, android.R.attr.isLightTheme)) {
            return true;
        }
        return themeBoolean(context, androidx.appcompat.R.attr.isLightTheme);
    }

    public static boolean themeBoolean(@NonNull Context context, int attr) {
        TypedArray a = context.obtainStyledAttributes(new int[] {attr});
        try {
            return a.getBoolean(0, false);
        } finally {
            a.recycle();
        }
    }

    /** Contrast ratio of two opaque colours (WCAG relative luminance). */
    public static double contrast(@ColorInt int a, @ColorInt int b) {
        return ColorUtils.calculateContrast(a | 0xFF000000, b | 0xFF000000);
    }

    @NonNull
    public static String hex(@ColorInt int color) {
        return String.format(Locale.ROOT, "#%08X", color);
    }

    /** {@link #screenshot(String, View)} of an activity's window. */
    public static void screenshot(@NonNull String name, @NonNull Activity activity) {
        screenshot(name, activity.getWindow().getDecorView());
    }

    /**
     * Saves a picture of {@code root} (an activity's or dialog's window, drawn in software, so
     * the system bars are not in it) when the run has {@code -e themeShots true}; no-op
     * otherwise. Files: {@code <external files>/theme-shots/<name>.png}. The window is drawn
     * rather than the screen captured because the emulator's screen capture returns blank
     * frames.
     */
    public static void screenshot(@NonNull String name, @NonNull View root) {
        capture(name, root, true);
    }

    /**
     * {@link #screenshot(String, Activity)} without waiting for the main thread to go idle, for
     * states that keep it busy (for example a loading indicator a test holds open).
     */
    public static void screenshotWithoutIdleWait(@NonNull String name,
                                                 @NonNull Activity activity) {
        capture(name, activity.getWindow().getDecorView(), false);
    }

    private static void capture(@NonNull String name, @NonNull View root, boolean waitForIdle) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("themeShots"))) {
            return;
        }
        if (waitForIdle) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        }
        try {
            Thread.sleep(400); // let ripples, dialogs and hint animations settle
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Bitmap[] drawn = new Bitmap[1];
        onMain(() -> {
            if (root.getWidth() == 0 || root.getHeight() == 0) {
                return;
            }
            drawn[0] = Bitmap.createBitmap(root.getWidth(), root.getHeight(),
                    Bitmap.Config.ARGB_8888);
            root.draw(new android.graphics.Canvas(drawn[0]));
        });
        Bitmap shot = drawn[0];
        if (shot == null) {
            return;
        }
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File dir = new File(target.getExternalFilesDir(null), "theme-shots");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return;
        }
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            shot.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (IOException ignored) {
            // Screenshots are an aid for review, not an assertion.
        } finally {
            shot.recycle();
        }
    }

    /** A test body that may throw. */
    public interface Body {
        void run() throws Exception;
    }

    /**
     * Runs {@code body} with the system in light ({@code "no"}) or dark ({@code "yes"}) mode,
     * then restores the mode the device had before.
     */
    public static void inSystemMode(@NonNull String mode, @NonNull Body body) throws Exception {
        String before = shell("cmd uimode night");
        try {
            shell("cmd uimode night " + mode);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            body.run();
        } finally {
            shell("cmd uimode night " + (before.contains("yes") ? "yes" : "no"));
        }
    }

    @NonNull
    public static String shell(@NonNull String command) throws IOException {
        android.os.ParcelFileDescriptor fd = InstrumentationRegistry.getInstrumentation()
                .getUiAutomation().executeShellCommand(command);
        try (java.io.InputStream in =
                     new android.os.ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int n;
            while ((n = in.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
            return out.toString("UTF-8");
        }
    }

    // ------------------------------------------------------------------ walker

    private static void walk(@NonNull View view, @ColorInt int base, @NonNull List<String> problems,
                             @NonNull int[] checked) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0f) {
            return;
        }
        if (view instanceof TextView) {
            check((TextView) view, base, problems, checked);
        }
        if (view instanceof TextInputLayout) {
            checkHint((TextInputLayout) view, base, problems, checked);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                walk(group.getChildAt(i), base, problems, checked);
            }
        }
    }

    private static void check(@NonNull TextView text, @ColorInt int base,
                              @NonNull List<String> problems, @NonNull int[] checked) {
        if (!text.isShown() || !text.isEnabled() || text.getWidth() == 0
                || text.getHeight() == 0) {
            return; // WCAG exempts inactive components; hidden or empty views show nothing
        }
        CharSequence shown = text.getText();
        @ColorInt int foreground;
        if (shown == null || shown.length() == 0) {
            CharSequence hint = text.getHint();
            if (hint == null || hint.length() == 0 || !(text instanceof EditText)) {
                return;
            }
            shown = hint;
            foreground = text.getCurrentHintTextColor();
        } else {
            foreground = text.getCurrentTextColor();
        }
        @ColorInt int raw = foreground;
        float alpha = effectiveAlpha(text);
        @ColorInt int background = onClockSelector(text)
                ? MaterialColors.getColor(text, androidx.appcompat.R.attr.colorPrimary)
                : behind(text, base);
        foreground = ColorUtils.setAlphaComponent(foreground,
                Math.round(Color.alpha(foreground) * alpha));
        @ColorInt int drawn = ColorUtils.compositeColors(foreground, background);
        double ratio = contrast(drawn, background);
        double min = isLarge(text) ? LARGE_TEXT_MIN : TEXT_MIN;
        checked[0]++;
        if (ratio < min) {
            problems.add(String.format(Locale.ROOT,
                    "%s \"%s\" %s (text %s, view alpha %.2f) on %s = %.2f < %.1f",
                    id(text), clip(shown), hex(drawn), hex(raw), alpha, hex(background), ratio,
                    min));
        }
    }

    /**
     * The time picker's selected number: the clock hand draws the primary-coloured selector
     * circle under it on a canvas, not as a view background, so the walker cannot see it.
     */
    private static boolean onClockSelector(@NonNull TextView text) {
        ViewParent parent = text.getParent();
        return text.isSelected() && parent != null
                && "ClockFaceView".equals(parent.getClass().getSimpleName());
    }

    /** The floating label of an empty, unfocused text field, drawn by the layout itself. */
    private static void checkHint(@NonNull TextInputLayout layout, @ColorInt int base,
                                  @NonNull List<String> problems, @NonNull int[] checked) {
        CharSequence hint = layout.getHint();
        ColorStateList colors = layout.getDefaultHintTextColor();
        if (!layout.isShown() || !layout.isEnabled() || hint == null || hint.length() == 0
                || colors == null) {
            return;
        }
        @ColorInt int foreground = colors.getColorForState(layout.getDrawableState(),
                colors.getDefaultColor());
        @ColorInt int background = behind(layout, base);
        @ColorInt int drawn = ColorUtils.compositeColors(foreground, background);
        double ratio = contrast(drawn, background);
        checked[0]++;
        if (ratio < TEXT_MIN) {
            problems.add(String.format(Locale.ROOT, "%s hint \"%s\" %s on %s = %.2f < %.1f",
                    id(layout), clip(hint), hex(drawn), hex(background), ratio, TEXT_MIN));
        }
    }

    /**
     * The opaque colour behind {@code view}: its own and its ancestors' fills, composited from
     * the window colour up.
     */
    @ColorInt
    static int behind(@NonNull View view, @ColorInt int base) {
        List<Integer> layers = new ArrayList<>(); // nearest first
        for (View current = view; current != null; current = parentView(current)) {
            Integer fill = fill(current);
            if (fill != null && Color.alpha(fill) > 0) {
                layers.add(fill);
                if (Color.alpha(fill) == 255) {
                    break;
                }
            }
        }
        @ColorInt int result = base;
        for (int i = layers.size() - 1; i >= 0; i--) {
            result = ColorUtils.compositeColors(layers.get(i), result);
        }
        return result | 0xFF000000;
    }

    /** The window's own background colour, or the theme's {@code android:colorBackground}. */
    @ColorInt
    static int windowColor(@NonNull View anyView) {
        View root = anyView.getRootView();
        Integer fill = drawableFill(root.getBackground(), root.getDrawableState());
        if (fill != null && Color.alpha(fill) == 255) {
            return fill;
        }
        TypedArray a = anyView.getContext().obtainStyledAttributes(
                new int[] {android.R.attr.colorBackground});
        try {
            return a.getColor(0, BLACK);
        } finally {
            a.recycle();
        }
    }

    @Nullable
    private static View parentView(@NonNull View view) {
        ViewParent parent = view.getParent();
        return parent instanceof View ? (View) parent : null;
    }

    /** What {@code view} paints behind its children, or null if nothing known. */
    @Nullable
    private static Integer fill(@NonNull View view) {
        int[] state = view.getDrawableState();
        if (view instanceof MaterialCardView) {
            ColorStateList card = ((MaterialCardView) view).getCardBackgroundColor();
            return card.getColorForState(state, card.getDefaultColor());
        }
        if (view instanceof Chip) {
            ColorStateList chip = ((Chip) view).getChipBackgroundColor();
            return chip == null ? null : chip.getColorForState(state, chip.getDefaultColor());
        }
        if (view instanceof TextInputLayout) {
            TextInputLayout layout = (TextInputLayout) view;
            if (layout.getBoxBackgroundMode() == TextInputLayout.BOX_BACKGROUND_FILLED) {
                return layout.getBoxBackgroundColor();
            }
            return null;
        }
        if (view instanceof EditText && view.getParent() != null
                && view.getParent().getParent() instanceof TextInputLayout) {
            return null; // the layout draws the box
        }
        Drawable background = view.getBackground();
        if (background == null) {
            return null;
        }
        ColorStateList tint = view.getBackgroundTintList();
        if (tint != null && (view instanceof MaterialButton || tintable(background))) {
            return tint.getColorForState(state, tint.getDefaultColor());
        }
        return drawableFill(background, state);
    }

    /** Snackbars and buttons tint a plain shape; other tinted backgrounds are not fills. */
    private static boolean tintable(@NonNull Drawable drawable) {
        return drawable instanceof GradientDrawable || drawable instanceof MaterialShapeDrawable;
    }

    @Nullable
    private static Integer drawableFill(@Nullable Drawable drawable, @NonNull int[] state) {
        if (drawable == null) {
            return null;
        }
        if (drawable instanceof ColorDrawable) {
            return ((ColorDrawable) drawable).getColor();
        }
        if (drawable instanceof MaterialShapeDrawable) {
            ColorStateList fill = ((MaterialShapeDrawable) drawable).getFillColor();
            return fill == null ? null : fill.getColorForState(state, fill.getDefaultColor());
        }
        if (drawable instanceof GradientDrawable) {
            ColorStateList fill = ((GradientDrawable) drawable).getColor();
            return fill == null ? null : fill.getColorForState(state, fill.getDefaultColor());
        }
        if (drawable instanceof DrawableWrapper) {
            return drawableFill(((DrawableWrapper) drawable).getDrawable(), state);
        }
        if (drawable instanceof LayerDrawable) {
            LayerDrawable layers = (LayerDrawable) drawable;
            for (int i = layers.getNumberOfLayers() - 1; i >= 0; i--) {
                if (layers.getId(i) == android.R.id.mask) {
                    continue; // a ripple's mask is never drawn
                }
                Integer fill = drawableFill(layers.getDrawable(i), state);
                if (fill != null && Color.alpha(fill) > 0) {
                    return fill;
                }
            }
        }
        return null; // ripples without content, selectors: transparent at rest
    }

    private static float effectiveAlpha(@NonNull View view) {
        float alpha = 1f;
        for (View current = view; current != null; current = parentView(current)) {
            alpha *= current.getAlpha();
        }
        return alpha;
    }

    /** WCAG large text: at least 18 pt (24 sp), or 14 pt (18.66 sp) bold. */
    private static boolean isLarge(@NonNull TextView text) {
        float sp = text.getTextSize() / text.getResources().getDisplayMetrics().scaledDensity;
        Typeface face = text.getTypeface();
        boolean bold = face != null && (face.isBold()
                || (Build.VERSION.SDK_INT >= 28 && face.getWeight() >= 600));
        return sp >= 24f || (bold && sp >= 18.66f);
    }

    @NonNull
    private static String id(@NonNull View view) {
        if (view.getId() == View.NO_ID) {
            return view.getClass().getSimpleName();
        }
        try {
            return view.getResources().getResourceEntryName(view.getId());
        } catch (RuntimeException e) {
            return view.getClass().getSimpleName();
        }
    }

    @NonNull
    private static String clip(@NonNull CharSequence text) {
        String s = text.toString().replace('\n', ' ');
        return s.length() > 40 ? s.substring(0, 40) + "…" : s;
    }

    private static void onMain(@NonNull Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }
}
