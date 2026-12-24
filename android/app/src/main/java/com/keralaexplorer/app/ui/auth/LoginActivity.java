package com.keralaexplorer.app.ui.auth;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.ViewModelProvider;

import com.keralaexplorer.app.BuildConfig;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.databinding.ActivityLoginBinding;
import com.keralaexplorer.app.ui.account.AccountActivity;
import com.keralaexplorer.app.ui.catalogue.DestinationListActivity;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;
import com.keralaexplorer.app.ui.common.ScreenLayout;

/**
 * Entry screen (DEVELOPMENT_PLAN Q-11). Requests the Android 17 local network permission on first
 * creation, then logs in or forwards an existing session to the signed-in screen.
 */
public class LoginActivity extends AppCompatActivity {

    /** Set when the session ended (refresh token invalid): shows a message once. */
    public static final String EXTRA_SESSION_EXPIRED =
            "com.keralaexplorer.app.extra.SESSION_EXPIRED";

    /** Debug-only server-status screen; its class exists only in the debug source set. */
    static final String SERVER_STATUS_ACTIVITY = "com.keralaexplorer.app.ui.health.HealthActivity";

    private ActivityLoginBinding binding;
    private LoginViewModel viewModel;
    @Nullable
    private AuthFormState.Status lastStatus;
    private boolean navigating;

    private final ActivityResultLauncher<String> initialPermissionRequest =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                    this::onInitialPermissionResult);
    private final ActivityResultLauncher<String> permissionReRequest =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                    this::onPermissionReRequestResult);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityLoginBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        // Insets go to the scrolling content only, so the background photo fills the window.
        ScreenLayout.applySystemBarInsets(binding.root);
        ScreenLayout.applyPanelWidth(binding.panel);
        ScreenLayout.applyPanelWidth(binding.permissionCard);
        applyBrandPlacement();

        viewModel = new ViewModelProvider(this).get(LoginViewModel.class);
        viewModel.getState().observe(this, this::render);
        viewModel.getPermissionPrompt().observe(this, this::renderPermissionPrompt);

        binding.loginButton.setOnClickListener(v -> submit());
        binding.passwordInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit();
                return true;
            }
            return false;
        });
        binding.createAccountButton.setOnClickListener(
                v -> startActivity(new Intent(this, RegisterActivity.class)));
        // Guests browse the public catalogue; back returns here to log in or register.
        binding.guestButton.setOnClickListener(
                v -> startActivity(DestinationListActivity.intent(this, true)));
        binding.permissionAllowButton.setOnClickListener(
                v -> permissionReRequest.launch(LocalNetworkPermission.PERMISSION));
        binding.permissionNotNowButton.setOnClickListener(
                v -> viewModel.showPermissionPrompt(LocalNetworkPermission.Action.NONE));
        if (BuildConfig.DEBUG) {
            binding.serverStatusButton.setVisibility(View.VISIBLE);
            binding.serverStatusButton.setOnClickListener(v -> startActivity(
                    new Intent().setClassName(getPackageName(), SERVER_STATUS_ACTIVITY)));
        }

        if (savedInstanceState == null) {
            if (getIntent().getBooleanExtra(EXTRA_SESSION_EXPIRED, false)) {
                viewModel.showSessionExpired();
            }
            LocalNetworkPermission.Action entry = LocalNetworkPermission.onEntry(
                    LocalNetworkPermission.isRequired(this), LocalNetworkPermission.isGranted(this));
            if (entry == LocalNetworkPermission.Action.REQUEST) {
                // Continues in onInitialPermissionResult, granted or not.
                initialPermissionRequest.launch(LocalNetworkPermission.PERMISSION);
            } else if (viewModel.hasSession()) {
                openAccount();
            }
        }
    }

    /**
     * PRODUCT_REQUIREMENTS §9.3.3: portrait keeps the brand above the panel with a vertical bias
     * of about 0.35; landscape or ≥ 600 dp wide puts the brand inside the panel and centres it.
     */
    private void applyBrandPlacement() {
        boolean inPanel = getResources().getBoolean(R.bool.login_brand_in_panel);
        binding.brandTitle.setVisibility(inPanel ? View.GONE : View.VISIBLE);
        binding.brandTagline.setVisibility(inPanel ? View.GONE : View.VISIBLE);
        binding.panelBrand.setVisibility(inPanel ? View.VISIBLE : View.GONE);
        ViewCompat.setAccessibilityHeading(inPanel ? binding.panelBrand : binding.brandTitle, true);
        setWeight(binding.topSpace, inPanel ? 50 : 35);
        setWeight(binding.bottomSpace, inPanel ? 50 : 65);
    }

    private static void setWeight(@NonNull View space, float weight) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) space.getLayoutParams();
        params.weight = weight;
        space.setLayoutParams(params);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Back from Settings with access allowed: the prompt is no longer needed.
        if (!LocalNetworkPermission.isMissing(this)) {
            viewModel.showPermissionPrompt(LocalNetworkPermission.Action.NONE);
        }
    }

    private void submit() {
        viewModel.submit(text(binding.emailInput.getText()), text(binding.passwordInput.getText()));
    }

    private void onInitialPermissionResult(boolean granted) {
        if (viewModel.hasSession()) {
            // The signed-in screen shows the unreachable state if access stays denied.
            openAccount();
            return;
        }
        if (!granted) {
            showPermissionPromptAfterDenial();
        }
    }

    private void onPermissionReRequestResult(boolean granted) {
        if (granted) {
            viewModel.showPermissionPrompt(LocalNetworkPermission.Action.NONE);
        } else {
            // Denied again: only Settings remains (TECHNICAL_DESIGN §A4.1).
            viewModel.setReRequestDenied();
            viewModel.showPermissionPrompt(LocalNetworkPermission.Action.SHOW_SETTINGS_HINT);
        }
    }

    private void showPermissionPromptAfterDenial() {
        viewModel.showPermissionPrompt(LocalNetworkPermission.afterDenial(
                LocalNetworkPermission.isRequired(this),
                LocalNetworkPermission.isGranted(this),
                LocalNetworkPermission.shouldShowRationale(this),
                viewModel.isReRequestDenied()));
    }

    private void render(@NonNull AuthFormState state) {
        boolean submitting = state.getStatus() == AuthFormState.Status.SUBMITTING;
        binding.progress.setVisibility(submitting ? View.VISIBLE : View.INVISIBLE);
        binding.emailInput.setEnabled(!submitting);
        binding.passwordInput.setEnabled(!submitting);
        binding.loginButton.setEnabled(!submitting);
        binding.createAccountButton.setEnabled(!submitting);
        binding.guestButton.setEnabled(!submitting);

        if (state.getStatus() == AuthFormState.Status.SIGNED_IN) {
            openAccount();
            return;
        }

        FormViews.showFieldProblem(binding.emailLayout, state.getFieldErrors().getEmail());
        FormViews.showFieldProblem(binding.passwordLayout, state.getFieldErrors().getPassword());
        FormViews.showFormError(binding.formError, state, false);

        boolean justFinished = lastStatus == AuthFormState.Status.SUBMITTING;
        lastStatus = state.getStatus();
        if (justFinished) {
            AppError error = state.getError();
            if (error != null && error.getKind() == AppError.Kind.UNREACHABLE
                    && LocalNetworkPermission.isMissing(this)) {
                showPermissionPromptAfterDenial();
            }
        }
        if (justFinished || !state.getFieldErrors().isEmpty()) {
            FormViews.focusFirstProblem(binding.emailLayout, binding.passwordLayout);
        }
    }

    private void renderPermissionPrompt(@NonNull LocalNetworkPermission.Action action) {
        switch (action) {
            case SHOW_RATIONALE:
                binding.permissionCard.setVisibility(View.VISIBLE);
                binding.permissionMessage.setText(R.string.local_network_rationale);
                binding.permissionActions.setVisibility(View.VISIBLE);
                break;
            case SHOW_SETTINGS_HINT:
                binding.permissionCard.setVisibility(View.VISIBLE);
                binding.permissionMessage.setText(R.string.local_network_settings_hint);
                binding.permissionActions.setVisibility(View.GONE);
                break;
            case NONE:
            case REQUEST:
            default:
                binding.permissionCard.setVisibility(View.GONE);
                break;
        }
    }

    private void openAccount() {
        if (navigating) {
            return;
        }
        navigating = true;
        startActivity(new Intent(this, AccountActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }

    @NonNull
    static String text(@Nullable CharSequence value) {
        return value == null ? "" : value.toString();
    }
}
