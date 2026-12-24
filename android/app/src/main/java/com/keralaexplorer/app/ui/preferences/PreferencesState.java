package com.keralaexplorer.app.ui.preferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.result.AppError;

import java.util.Collections;
import java.util.List;

/** Immutable state of the preferences screen. */
public final class PreferencesState {

    public enum Status {
        /** Categories and preferences in flight. */
        LOADING,
        /** Loading failed; retry available. Nothing can be saved, so nothing is overwritten. */
        LOAD_FAILED,
        /** The form is shown and editable. */
        EDITING,
        /** {@code PUT} in flight; the form stays visible but is not editable. */
        SAVING,
        /** {@code PUT} failed; the form keeps the user's answers. */
        SAVE_FAILED,
        /** Saved; the screen moves on. */
        SAVED,
        /** No session, or it ended: log in again. */
        SIGNED_OUT
    }

    @NonNull
    private final Status status;
    @NonNull
    private final List<CodeName> categories;
    @Nullable
    private final PreferencesForm form;
    @Nullable
    private final AppError error;

    PreferencesState(@NonNull Status status, @NonNull List<CodeName> categories,
                     @Nullable PreferencesForm form, @Nullable AppError error) {
        this.status = status;
        this.categories = Collections.unmodifiableList(categories);
        this.form = form == null ? null : form.copy();
        this.error = error;
    }

    @NonNull
    static PreferencesState loading() {
        return new PreferencesState(Status.LOADING, Collections.emptyList(), null, null);
    }

    @NonNull
    public Status getStatus() {
        return status;
    }

    /** Category options in display order; empty until a catalogue is imported (Q-19). */
    @NonNull
    public List<CodeName> getCategories() {
        return categories;
    }

    /** A snapshot of the answers; {@code null} while loading or when loading failed. */
    @Nullable
    public PreferencesForm getForm() {
        return form == null ? null : form.copy();
    }

    @Nullable
    public AppError getError() {
        return error;
    }

    public boolean isEditable() {
        return status == Status.EDITING || status == Status.SAVE_FAILED;
    }

    /** True when a save failed because a chosen category no longer exists. */
    public boolean isUnknownCategoryError() {
        if (status != Status.SAVE_FAILED || error == null
                || error.getKind() != AppError.Kind.VALIDATION_ERROR) {
            return false;
        }
        for (AppError.FieldError detail : error.getFieldErrors()) {
            if ("UNKNOWN_CATEGORY".equals(detail.getCode())) {
                return true;
            }
        }
        return false;
    }
}
