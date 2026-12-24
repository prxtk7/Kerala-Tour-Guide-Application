package com.keralaexplorer.app.ui.health;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.color.MaterialColors;
import com.keralaexplorer.app.BuildConfig;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.databinding.ActivityHealthBinding;

/**
 * Debug-only server-status screen (M1; reachable from login since M2). Shows whether the
 * Kerala Explorer backend is reachable and healthy.
 */
public class HealthActivity extends AppCompatActivity {

    /**
     * Android 17 local network protection: apps targeting API 37 need this permission to reach
     * hosts on the local network, which includes the emulator's 10.0.2.2. Only the debug
     * manifest declares it, so release builds never request it.
     */
    private static final String PERMISSION_ACCESS_LOCAL_NETWORK =
            "android.permission.ACCESS_LOCAL_NETWORK";
    private static final int API_LEVEL_LOCAL_NETWORK_PROTECTION = 37;

    private ActivityHealthBinding binding;
    private HealthViewModel viewModel;

    private final ActivityResultLauncher<String> localNetworkPermissionRequest =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                    granted -> viewModel.refresh());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityHealthBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        applySystemBarInsets();
        ViewCompat.setAccessibilityHeading(binding.appTitle, true);

        binding.serverUrl.setText(getString(R.string.health_server, BuildConfig.API_BASE_URL));

        viewModel = new ViewModelProvider(this).get(HealthViewModel.class);
        viewModel.getState().observe(this, this::render);
        binding.retryButton.setOnClickListener(v -> viewModel.refresh());

        if (savedInstanceState == null && isLocalNetworkPermissionMissing()) {
            // The check runs from the permission result callback, granted or not.
            localNetworkPermissionRequest.launch(PERMISSION_ACCESS_LOCAL_NETWORK);
        } else {
            viewModel.startIfNeeded();
        }
    }

    private void render(@NonNull HealthUiState state) {
        boolean loading = state.getStatus() == HealthUiState.Status.LOADING;
        binding.progress.setVisibility(loading ? View.VISIBLE : View.GONE);
        binding.retryButton.setEnabled(!loading);

        @StringRes int title;
        @StringRes int message;
        switch (state.getStatus()) {
            case HEALTHY:
                title = R.string.health_ok_title;
                message = R.string.health_ok_message;
                break;
            case DATABASE_UNAVAILABLE:
                title = R.string.health_db_unavailable_title;
                message = R.string.health_db_unavailable_message;
                break;
            case UNREACHABLE:
                title = R.string.health_unreachable_title;
                message = R.string.health_unreachable_message;
                break;
            case UNEXPECTED_RESPONSE:
                title = R.string.health_unexpected_title;
                message = R.string.health_unexpected_message;
                break;
            case LOADING:
            default:
                title = R.string.health_checking_title;
                message = R.string.health_checking_message;
                break;
        }
        binding.statusTitle.setText(title);
        binding.statusMessage.setText(message);
        binding.statusTitle.setTextColor(
                MaterialColors.getColor(binding.statusTitle, titleColorAttr(state.getStatus())));

        String detail = detailText(state);
        binding.statusDetail.setText(detail);
        binding.statusDetail.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static int titleColorAttr(@NonNull HealthUiState.Status status) {
        switch (status) {
            case HEALTHY:
                return androidx.appcompat.R.attr.colorPrimary;
            case LOADING:
                return com.google.android.material.R.attr.colorOnSurface;
            default:
                return androidx.appcompat.R.attr.colorError;
        }
    }

    @NonNull
    private String detailText(@NonNull HealthUiState state) {
        if (state.getStatus() == HealthUiState.Status.UNREACHABLE
                && isLocalNetworkPermissionMissing()) {
            return getString(R.string.health_local_network_denied);
        }
        if (state.getVersion() != null) {
            return getString(R.string.health_version, state.getVersion());
        }
        if (state.getHttpCode() != 0) {
            return getString(R.string.health_http_code, state.getHttpCode());
        }
        return "";
    }

    /** True only on API 37+, when this build declares the permission and it is not granted. */
    private boolean isLocalNetworkPermissionMissing() {
        return Build.VERSION.SDK_INT >= API_LEVEL_LOCAL_NETWORK_PROTECTION
                && declaresPermission(PERMISSION_ACCESS_LOCAL_NETWORK)
                && ContextCompat.checkSelfPermission(this, PERMISSION_ACCESS_LOCAL_NETWORK)
                        != PackageManager.PERMISSION_GRANTED;
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private boolean declaresPermission(@NonNull String permission) {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(),
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS));
            if (info.requestedPermissions != null) {
                for (String requested : info.requestedPermissions) {
                    if (permission.equals(requested)) {
                        return true;
                    }
                }
            }
        } catch (PackageManager.NameNotFoundException e) {
            // Own package is always installed; treat as not declared.
        }
        return false;
    }

    /** targetSdk 35+ draws edge to edge; keep content clear of system bars and cutouts. */
    private void applySystemBarInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
    }
}
