package com.keralaexplorer.app.ui.preferences;

import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.model.Preferences;
import com.keralaexplorer.app.data.repository.CatalogueRepository;
import com.keralaexplorer.app.data.repository.PreferencesRepository;
import com.keralaexplorer.app.data.result.AppError;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import okhttp3.ResponseBody;
import retrofit2.Call;

/**
 * Travel preferences questionnaire and settings (FR-010, FR-011). Loads the category options
 * ({@code GET /categories}, public) and the user's preferences ({@code GET /users/me/preferences})
 * together; the form is editable only when both arrived, because saving replaces every field
 * (TECHNICAL_DESIGN §C5.6). Answers live here, so they survive configuration changes.
 */
public class PreferencesViewModel extends ViewModel {

    private final PreferencesRepository preferencesRepository;
    private final CatalogueRepository catalogueRepository;
    private final MutableLiveData<PreferencesState> state =
            new MutableLiveData<>(PreferencesState.loading());
    private final List<Call<ResponseBody>> inFlight = new ArrayList<>();

    private boolean started;
    private boolean markCompletedOnSave;
    @NonNull
    private volatile PreferencesState.Status status = PreferencesState.Status.LOADING;
    private int generation;
    @NonNull
    private List<CodeName> categories = Collections.emptyList();
    @Nullable
    private PreferencesForm form;
    // Results of the current load; guarded by "this" (callbacks may arrive on any thread).
    @Nullable
    private List<CodeName> loadedCategories;
    @Nullable
    private Preferences loadedPreferences;
    @Nullable
    private AppError loadError;

    public PreferencesViewModel() {
        this(AppContainer.get().getPreferencesRepository(),
                AppContainer.get().getCatalogueRepository());
    }

    PreferencesViewModel(@NonNull PreferencesRepository preferencesRepository,
                         @NonNull CatalogueRepository catalogueRepository) {
        this.preferencesRepository = preferencesRepository;
        this.catalogueRepository = catalogueRepository;
    }

    @NonNull
    public LiveData<PreferencesState> getState() {
        return state;
    }

    /**
     * Loads once; later calls (e.g. after rotation) do nothing. {@code questionnaire}: saving
     * also records the questionnaire as completed (FR-010).
     */
    public void startIfNeeded(boolean questionnaire) {
        if (started) {
            return;
        }
        started = true;
        markCompletedOnSave = questionnaire;
        load();
    }

    /** Reloads categories and preferences; unsaved answers are discarded. */
    public void load() {
        cancelInFlight();
        if (!preferencesRepository.hasSession()) {
            publish(PreferencesState.Status.SIGNED_OUT, AppError.sessionExpired());
            return;
        }
        int requestGeneration = ++generation;
        synchronized (this) {
            loadedCategories = null;
            loadedPreferences = null;
            loadError = null;
        }
        form = null;
        status = PreferencesState.Status.LOADING;
        state.setValue(PreferencesState.loading());
        inFlight.add(catalogueRepository.getCategories(result -> {
            synchronized (this) {
                if (requestGeneration != generation) {
                    return;
                }
                if (result.isSuccess()) {
                    loadedCategories = result.getValue();
                } else if (loadError == null) {
                    loadError = result.getError();
                }
                finishLoadIfComplete();
            }
        }));
        inFlight.add(preferencesRepository.getPreferences(result -> {
            synchronized (this) {
                if (requestGeneration != generation) {
                    return;
                }
                if (result.isSuccess()) {
                    loadedPreferences = result.getValue();
                } else if (loadError == null
                        || result.getError().getKind() == AppError.Kind.SESSION_EXPIRED) {
                    loadError = result.getError();
                }
                finishLoadIfComplete();
            }
        }));
    }

    /** Called with the lock held. */
    private void finishLoadIfComplete() {
        if (loadError != null) {
            if (loadError.getKind() == AppError.Kind.SESSION_EXPIRED) {
                publish(PreferencesState.Status.SIGNED_OUT, loadError);
                return;
            }
            // Wait for both answers only when both may still succeed.
            publish(PreferencesState.Status.LOAD_FAILED, loadError);
            return;
        }
        if (loadedCategories == null || loadedPreferences == null) {
            return;
        }
        categories = loadedCategories;
        form = PreferencesForm.from(loadedPreferences);
        publish(PreferencesState.Status.EDITING, null);
    }

    /** Returns {@code false}, changing nothing, when the 12-category limit is reached. */
    public boolean setCategorySelected(@NonNull String code, boolean selected) {
        if (!isEditable()) {
            return false;
        }
        boolean changed = form.setCategorySelected(code, selected);
        publish(PreferencesState.Status.EDITING, null);
        return changed;
    }

    public void setPace(@NonNull String pace) {
        if (isEditable()) {
            form.setPace(pace);
            publish(PreferencesState.Status.EDITING, null);
        }
    }

    public void setStartMinutes(int minutes) {
        if (isEditable()) {
            form.setStartMinutes(minutes);
            publish(PreferencesState.Status.EDITING, null);
        }
    }

    public void setEndMinutes(int minutes) {
        if (isEditable()) {
            form.setEndMinutes(minutes);
            publish(PreferencesState.Status.EDITING, null);
        }
    }

    /**
     * Sends the answers ({@code PUT /users/me/preferences}). Does nothing while the daily window
     * is invalid; the screen shows the problem from the form.
     */
    public void save() {
        if (!isEditable() || form.windowProblem() != null) {
            return;
        }
        cancelInFlight();
        int requestGeneration = ++generation;
        publish(PreferencesState.Status.SAVING, null);
        inFlight.add(preferencesRepository.savePreferences(
                form.toRequest(categories, markCompletedOnSave), result -> {
                    synchronized (this) {
                        if (requestGeneration != generation) {
                            return;
                        }
                        if (result.isSuccess()) {
                            form = PreferencesForm.from(result.getValue());
                            publish(PreferencesState.Status.SAVED, null);
                            return;
                        }
                        AppError error = result.getError();
                        publish(error.getKind() == AppError.Kind.SESSION_EXPIRED
                                ? PreferencesState.Status.SIGNED_OUT
                                : PreferencesState.Status.SAVE_FAILED, error);
                    }
                }));
    }

    private boolean isEditable() {
        return form != null && (status == PreferencesState.Status.EDITING
                || status == PreferencesState.Status.SAVE_FAILED);
    }

    private void publish(@NonNull PreferencesState.Status next, @Nullable AppError error) {
        status = next;
        PreferencesState value = new PreferencesState(next, categories, form, error);
        if (Looper.myLooper() == Looper.getMainLooper()) {
            state.setValue(value);
        } else {
            state.postValue(value);
        }
    }

    @Override
    protected void onCleared() {
        cancelInFlight();
    }

    private void cancelInFlight() {
        for (Call<ResponseBody> call : inFlight) {
            call.cancel();
        }
        inFlight.clear();
    }
}
