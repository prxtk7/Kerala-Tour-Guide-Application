package com.keralaexplorer.app.ui.auth;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.textfield.TextInputLayout;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.ui.common.ErrorMessages;
import com.keralaexplorer.app.ui.common.LocalNetworkPermission;

/** Renders {@link AuthFormState} errors onto form views. */
final class FormViews {

    private FormViews() {
    }

    /** Shows or clears a field error; Material shows it with text and an error icon. */
    static void showFieldProblem(@NonNull TextInputLayout layout, @Nullable FieldProblem problem) {
        layout.setError(problem == null ? null : layout.getContext().getString(problem.getMessageRes()));
    }

    /**
     * Shows the form-level message for {@code state}: the request error, unless every problem is
     * already shown on a field. {@code unreachableHint} replaces the unreachable message when the
     * local network permission is missing (TECHNICAL_DESIGN §A4.1).
     */
    static void showFormError(@NonNull TextView view, @NonNull AuthFormState state,
                              boolean unreachableHint) {
        AppError error = state.getError();
        AuthFormErrors fields = state.getFieldErrors();
        boolean shownOnFields = error != null
                && error.getKind() == AppError.Kind.VALIDATION_ERROR
                && !fields.isEmpty() && !fields.hasOther();
        if (error == null || shownOnFields) {
            view.setText(null);
            view.setVisibility(View.GONE);
            return;
        }
        view.setText(message(view.getContext(), error, unreachableHint));
        view.setVisibility(View.VISIBLE);
    }

    @NonNull
    static String message(@NonNull Context context, @NonNull AppError error,
                          boolean unreachableHint) {
        if (unreachableHint && error.getKind() == AppError.Kind.UNREACHABLE
                && LocalNetworkPermission.isMissing(context)) {
            return context.getString(R.string.local_network_settings_hint);
        }
        return ErrorMessages.describe(context.getResources(), error);
    }

    /** Moves accessibility focus to the first field with a problem. */
    static void focusFirstProblem(@NonNull TextInputLayout... layouts) {
        for (TextInputLayout layout : layouts) {
            if (layout.getError() != null && layout.getEditText() != null) {
                layout.getEditText().requestFocus();
                return;
            }
        }
    }
}
