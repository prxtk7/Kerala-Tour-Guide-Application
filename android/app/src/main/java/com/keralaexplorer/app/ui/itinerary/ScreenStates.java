package com.keralaexplorer.app.ui.itinerary;

import android.app.Activity;
import android.content.Intent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.databinding.ViewScreenStateBinding;
import com.keralaexplorer.app.ui.auth.LoginActivity;
import com.keralaexplorer.app.ui.common.ErrorMessages;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;

/** Shared loading, empty and error rendering and the route back to login. */
final class ScreenStates {

    private ScreenStates() {
    }

    static void loading(@NonNull ViewScreenStateBinding state, @StringRes int title) {
        state.getRoot().setVisibility(View.VISIBLE);
        state.progress.setVisibility(View.VISIBLE);
        state.progress.setContentDescription(state.getRoot().getContext().getString(title));
        state.stateTitle.setText(title);
        state.stateMessage.setVisibility(View.GONE);
        state.stateHint.setVisibility(View.GONE);
        state.stateAction.setVisibility(View.GONE);
    }

    static void message(@NonNull ViewScreenStateBinding state, @StringRes int title,
                        @Nullable CharSequence message, @StringRes int action,
                        @Nullable View.OnClickListener onAction) {
        state.getRoot().setVisibility(View.VISIBLE);
        state.progress.setVisibility(View.GONE);
        state.stateTitle.setText(title);
        state.stateMessage.setText(message);
        state.stateMessage.setVisibility(message == null ? View.GONE : View.VISIBLE);
        state.stateHint.setVisibility(View.GONE);
        if (onAction != null) {
            state.stateAction.setText(action);
            state.stateAction.setOnClickListener(onAction);
            state.stateAction.setVisibility(View.VISIBLE);
        } else {
            state.stateAction.setVisibility(View.GONE);
        }
    }

    static void error(@NonNull Activity activity, @NonNull ViewScreenStateBinding state,
                      @StringRes int title, @Nullable AppError error,
                      @NonNull View.OnClickListener retry) {
        message(state, title, describe(activity, error), R.string.catalogue_retry, retry);
        if (error != null && error.getKind() == AppError.Kind.UNREACHABLE
                && LocalNetworkPermission.isMissing(activity)) {
            state.stateHint.setText(R.string.local_network_settings_hint);
            state.stateHint.setVisibility(View.VISIBLE);
        }
    }

    @NonNull
    static String describe(@NonNull Activity activity, @Nullable AppError error) {
        return error == null ? activity.getString(R.string.error_unexpected)
                : ErrorMessages.describe(activity.getResources(), error);
    }

    /** The session ended (refresh rejected) or never existed: log in again. */
    static void openLogin(@NonNull Activity activity) {
        activity.startActivity(new Intent(activity, LoginActivity.class)
                .putExtra(LoginActivity.EXTRA_SESSION_EXPIRED, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        activity.finish();
    }
}
