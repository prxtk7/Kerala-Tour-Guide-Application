package com.keralaexplorer.app.ui.auth;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.ViewModelProvider;

import com.keralaexplorer.app.databinding.ActivityRegisterBinding;
import com.keralaexplorer.app.ui.preferences.PreferencesActivity;
import com.keralaexplorer.app.ui.common.ScreenLayout;

/**
 * Account registration (FR-001). Reached from login; success opens the travel preferences
 * questionnaire (FR-010).
 */
public class RegisterActivity extends AppCompatActivity {

    private ActivityRegisterBinding binding;
    private RegisterViewModel viewModel;
    @Nullable
    private AuthFormState.Status lastStatus;
    private boolean navigating;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityRegisterBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenLayout.applySystemBarInsets(binding.getRoot());
        ScreenLayout.applyPanelWidth(binding.panel);
        ViewCompat.setAccessibilityHeading(binding.screenTitle, true);

        viewModel = new ViewModelProvider(this).get(RegisterViewModel.class);
        viewModel.getState().observe(this, this::render);

        binding.registerButton.setOnClickListener(v -> submit());
        binding.passwordInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit();
                return true;
            }
            return false;
        });
        binding.haveAccountButton.setOnClickListener(v -> finish());
    }

    private void submit() {
        viewModel.submit(LoginActivity.text(binding.emailInput.getText()),
                LoginActivity.text(binding.passwordInput.getText()),
                LoginActivity.text(binding.displayNameInput.getText()));
    }

    private void render(@NonNull AuthFormState state) {
        boolean submitting = state.getStatus() == AuthFormState.Status.SUBMITTING;
        binding.progress.setVisibility(submitting ? View.VISIBLE : View.INVISIBLE);
        binding.displayNameInput.setEnabled(!submitting);
        binding.emailInput.setEnabled(!submitting);
        binding.passwordInput.setEnabled(!submitting);
        binding.registerButton.setEnabled(!submitting);
        binding.haveAccountButton.setEnabled(!submitting);

        if (state.getStatus() == AuthFormState.Status.SIGNED_IN) {
            openQuestionnaire();
            return;
        }

        AuthFormErrors fields = state.getFieldErrors();
        FormViews.showFieldProblem(binding.displayNameLayout, fields.getDisplayName());
        FormViews.showFieldProblem(binding.emailLayout, fields.getEmail());
        FormViews.showFieldProblem(binding.passwordLayout, fields.getPassword());
        FormViews.showFormError(binding.formError, state, true);

        boolean justFinished = lastStatus == AuthFormState.Status.SUBMITTING;
        lastStatus = state.getStatus();
        if (justFinished || !fields.isEmpty()) {
            FormViews.focusFirstProblem(
                    binding.displayNameLayout, binding.emailLayout, binding.passwordLayout);
        }
    }

    private void openQuestionnaire() {
        if (navigating) {
            return;
        }
        navigating = true;
        // FR-010: the questionnaire follows first registration; it leads on to the list.
        startActivity(PreferencesActivity.questionnaire(this)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }
}
