package com.keralaexplorer.app.ui.account;

import android.content.Intent;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.lifecycle.ViewModelProvider;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.UserResponse;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.data.selection.SelectionStore;
import com.keralaexplorer.app.databinding.ActivityAccountBinding;
import com.keralaexplorer.app.ui.auth.LoginActivity;
import com.keralaexplorer.app.ui.catalogue.DestinationListActivity;
import com.keralaexplorer.app.ui.common.ErrorMessages;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;
import com.keralaexplorer.app.ui.common.ScreenLayout;
import com.keralaexplorer.app.ui.itinerary.ItineraryListActivity;
import com.keralaexplorer.app.ui.preferences.PreferencesActivity;
import com.keralaexplorer.app.ui.selection.SelectionActivity;

/**
 * Signed-in homepage: brand and greeting, the primary entry to the destinations, one grouped
 * list (saved itineraries FR-055, trip selection FR-040 with its local count, travel preferences
 * FR-011), the account from {@code GET /users/me}, and logout.
 *
 * <p>The entries never depend on the profile request: they work while it loads and after it
 * fails. The selection count comes from the local {@link SelectionStore} only (no request) and is
 * re-read in {@link #onResume()}, so it is current after returning from any other screen.
 */
public class AccountActivity extends AppCompatActivity {

    private ActivityAccountBinding binding;
    private AccountViewModel viewModel;
    private boolean navigating;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAccountBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        applyContentWidth(binding.heroText);
        applyContentWidth(binding.content);
        keepHeroFocusInWindow(binding.heroPhoto, binding.heroWindow);
        ViewCompat.setAccessibilityHeading(binding.brandTitle, true);
        ViewCompat.setAccessibilityHeading(binding.greeting, true);
        ViewCompat.setAccessibilityHeading(binding.accountHeading, true);
        announceAsButton(binding.itinerariesButton);
        announceAsButton(binding.selectionButton);
        announceAsButton(binding.preferencesButton);
        describeRow(binding.itinerariesButton, binding.itinerariesTitle,
                binding.itinerariesDetail);
        describeRow(binding.preferencesButton, binding.preferencesTitle,
                binding.preferencesDetail);

        viewModel = new ViewModelProvider(this).get(AccountViewModel.class);
        if (!viewModel.hasSession()) {
            openLogin(false);
            return;
        }
        viewModel.getState().observe(this, this::render);
        binding.retryButton.setOnClickListener(v -> viewModel.refresh());
        binding.logoutButton.setOnClickListener(v -> viewModel.logout());
        binding.browseButton.setOnClickListener(
                v -> startActivity(DestinationListActivity.intent(this, false)));
        binding.preferencesButton.setOnClickListener(
                v -> startActivity(PreferencesActivity.settings(this)));
        binding.selectionButton.setOnClickListener(
                v -> startActivity(SelectionActivity.intent(this)));
        binding.itinerariesButton.setOnClickListener(
                v -> startActivity(ItineraryListActivity.intent(this)));
        viewModel.startIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!navigating) {
            showSelectionCount();
        }
    }

    /** "n of 20 selected" from the local store; re-read on every return to the homepage. */
    private void showSelectionCount() {
        SelectionStore store = AppContainer.get().getSelectionStore();
        binding.selectionCount.setText(getString(R.string.home_selection_count,
                store.size(), SelectionStore.MAX_DESTINATIONS));
        describeRow(binding.selectionButton, binding.selectionTitle, binding.selectionCount);
    }

    private void render(@NonNull AccountUiState state) {
        if (state.getStatus() == AccountUiState.Status.SIGNED_OUT) {
            openLogin(state.isSessionExpired());
            return;
        }
        boolean loading = state.getStatus() == AccountUiState.Status.LOADING;
        binding.loadingGroup.setVisibility(loading ? View.VISIBLE : View.GONE);

        UserResponse user = state.getUser();
        binding.userGroup.setVisibility(user != null ? View.VISIBLE : View.GONE);
        if (user != null) {
            binding.displayName.setText(user.getDisplayName());
            binding.email.setText(user.getEmail());
        }
        String name = user != null ? user.getDisplayName() : null;
        binding.greeting.setText(name != null && !name.trim().isEmpty()
                ? getString(R.string.home_greeting, name.trim())
                : getString(R.string.home_greeting_default));

        AppError error = state.getError();
        boolean failed = state.getStatus() == AccountUiState.Status.FAILED && error != null;
        binding.errorText.setVisibility(failed ? View.VISIBLE : View.GONE);
        binding.retryButton.setVisibility(failed ? View.VISIBLE : View.GONE);
        boolean permissionHint = failed && error.getKind() == AppError.Kind.UNREACHABLE
                && LocalNetworkPermission.isMissing(this);
        binding.errorHint.setVisibility(permissionHint ? View.VISIBLE : View.GONE);
        if (failed) {
            binding.errorText.setText(ErrorMessages.describe(getResources(), error));
            if (permissionHint) {
                binding.errorHint.setText(R.string.local_network_settings_hint);
            }
        }
    }

    private void openLogin(boolean sessionExpired) {
        if (navigating) {
            return;
        }
        navigating = true;
        startActivity(new Intent(this, LoginActivity.class)
                .putExtra(LoginActivity.EXTRA_SESSION_EXPIRED, sessionExpired)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }

    /** One spoken label per row: "title, detail". */
    private void describeRow(@NonNull View row, @NonNull TextView title,
                             @NonNull TextView detail) {
        CharSequence secondary = detail.getText();
        row.setContentDescription(secondary == null || secondary.length() == 0
                ? title.getText()
                : getString(R.string.home_row_description, title.getText(), secondary));
    }

    /** Rows are plain layouts; TalkBack should still say "button" / "double-tap to activate". */
    private static void announceAsButton(@NonNull View row) {
        ViewCompat.setAccessibilityDelegate(row, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                                                          @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
    }

    /**
     * Hero photograph: scale it to cover the hero (never stretched) and place its focus point, the
     * houseboat ({@code home_hero_focus_x/y}), at the centre of the photo window, clamped so the
     * image always covers the hero. Checked before every draw, after layout is complete, so text
     * reflow, font scale and rotation never show a misplaced frame; the matrix is only replaced
     * when it changes. The black fallback drawable has no intrinsic size and simply fills the view.
     */
    private static void keepHeroFocusInWindow(@NonNull ImageView photo, @NonNull View window) {
        float focusX = photo.getResources().getFraction(R.fraction.home_hero_focus_x, 1, 1);
        float focusY = photo.getResources().getFraction(R.fraction.home_hero_focus_y, 1, 1);
        Matrix matrix = new Matrix();
        int[] photoAt = new int[2];
        int[] windowAt = new int[2];
        photo.getViewTreeObserver().addOnPreDrawListener(() -> {
            Drawable image = photo.getDrawable();
            int viewWidth = photo.getWidth();
            int viewHeight = photo.getHeight();
            if (image == null || viewWidth == 0 || viewHeight == 0
                    || image.getIntrinsicWidth() <= 0 || image.getIntrinsicHeight() <= 0) {
                return true;
            }
            float imageWidth = image.getIntrinsicWidth();
            float imageHeight = image.getIntrinsicHeight();
            float scale = Math.max(viewWidth / imageWidth, viewHeight / imageHeight);
            photo.getLocationInWindow(photoAt);
            window.getLocationInWindow(windowAt);
            float targetY = windowAt[1] - photoAt[1] + window.getHeight() / 2f;
            float dx = clamp(viewWidth / 2f - focusX * imageWidth * scale,
                    viewWidth - imageWidth * scale);
            float dy = clamp(targetY - focusY * imageHeight * scale,
                    viewHeight - imageHeight * scale);
            matrix.setScale(scale, scale);
            matrix.postTranslate(Math.round(dx), Math.round(dy));
            if (!matrix.equals(photo.getImageMatrix())) {
                photo.setImageMatrix(matrix); // copies the values
            }
            return true;
        });
    }

    /** {@code value} limited to {@code [min, 0]} (min ≤ 0: the overflow of a covering image). */
    private static float clamp(float value, float min) {
        return Math.max(min, Math.min(0f, value));
    }

    /** Content column: full width on phones, at most 600 dp (centred) on wider screens. */
    private static void applyContentWidth(@NonNull View content) {
        int maxWidth = content.getResources().getDimensionPixelSize(R.dimen.home_content_max_width);
        int screenWidth = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                content.getResources().getConfiguration().screenWidthDp,
                content.getResources().getDisplayMetrics()));
        if (screenWidth <= maxWidth) {
            return;
        }
        ViewGroup.LayoutParams params = content.getLayoutParams();
        params.width = maxWidth;
        content.setLayoutParams(params);
    }
}
