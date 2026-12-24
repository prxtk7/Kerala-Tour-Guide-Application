package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.data.repository.ItineraryRepository;
import com.keralaexplorer.app.data.result.AppError;

import okhttp3.ResponseBody;
import retrofit2.Call;

/**
 * The schedule editor (FR-063, FR-067). Edits change a {@link ScheduleDraft}; saving sends it
 * with the version it was based on. A {@code 409 VERSION_CONFLICT} keeps the draft, changes
 * nothing on the server and asks the user to reload: nothing is ever overwritten silently or
 * retried with a newer version.
 */
public class ScheduleEditViewModel extends ViewModel {

    /** Immutable screen state. */
    public static final class State {
        public enum Status {
            LOADING, LOAD_FAILED, EDITING, SAVING, SAVE_FAILED, CONFLICT, SAVED, SIGNED_OUT
        }

        @NonNull
        public final Status status;
        /** A snapshot of the draft; {@code null} until loaded. */
        @Nullable
        public final ScheduleDraft draft;
        @Nullable
        public final AppError error;

        State(@NonNull Status status, @Nullable ScheduleDraft draft, @Nullable AppError error) {
            this.status = status;
            this.draft = draft == null ? null : draft.copy();
            this.error = error;
        }

        public boolean isEditable() {
            return draft != null && (status == Status.EDITING || status == Status.SAVE_FAILED);
        }
    }

    private final ItineraryRepository repository;
    private final MutableLiveData<State> state =
            new MutableLiveData<>(new State(State.Status.LOADING, null, null));
    private long itineraryId;
    @Nullable
    private ScheduleDraft draft;
    @Nullable
    private Call<ResponseBody> inFlight;

    public ScheduleEditViewModel() {
        this(AppContainer.get().getItineraryRepository());
    }

    ScheduleEditViewModel(@NonNull ItineraryRepository repository) {
        this.repository = repository;
    }

    @NonNull
    public LiveData<State> getState() {
        return state;
    }

    public void startIfNeeded(long id) {
        if (itineraryId == id) {
            return;
        }
        itineraryId = id;
        reload();
    }

    /** Loads the latest saved version and starts a new draft from it (discarding edits). */
    public void reload() {
        cancel();
        if (!repository.hasSession()) {
            state.setValue(new State(State.Status.SIGNED_OUT, null, AppError.sessionExpired()));
            return;
        }
        draft = null;
        state.setValue(new State(State.Status.LOADING, null, null));
        inFlight = repository.get(itineraryId, result -> {
            inFlight = null;
            if (result.isSuccess()) {
                draft = ScheduleDraft.from(result.getValue());
                state.setValue(new State(State.Status.EDITING, draft, null));
            } else if (result.getError().getKind() == AppError.Kind.SESSION_EXPIRED) {
                state.setValue(new State(State.Status.SIGNED_OUT, null, result.getError()));
            } else {
                state.setValue(new State(State.Status.LOAD_FAILED, null, result.getError()));
            }
        });
    }

    /** Applies one edit to the draft; {@code false} when nothing changed or editing is locked. */
    public boolean edit(@NonNull Edit edit) {
        State current = state.getValue();
        if (draft == null || current == null || !current.isEditable()) {
            return false;
        }
        boolean changed = edit.apply(draft);
        if (changed) {
            state.setValue(new State(State.Status.EDITING, draft, null));
        }
        return changed;
    }

    /** One change to the draft. */
    public interface Edit {
        boolean apply(@NonNull ScheduleDraft draft);
    }

    /** True when there are unsaved changes. */
    public boolean hasChanges() {
        return draft != null && draft.isChanged();
    }

    /**
     * Sends the draft ({@code PUT /schedule}). Does nothing without changes or with an invalid
     * day window; the screen shows those from the draft.
     */
    public void save() {
        State current = state.getValue();
        if (draft == null || current == null || !current.isEditable() || !draft.isChanged()
                || !draft.invalidDayWindows().isEmpty()) {
            return;
        }
        ScheduleDraft sent = draft;
        state.setValue(new State(State.Status.SAVING, sent, null));
        inFlight = repository.saveSchedule(itineraryId, sent.toRequest(), result -> {
            inFlight = null;
            if (result.isSuccess()) {
                ItineraryResponse saved = result.getValue();
                draft = ScheduleDraft.from(saved);
                state.setValue(new State(State.Status.SAVED, draft, null));
                return;
            }
            AppError error = result.getError();
            switch (error.getKind()) {
                case SESSION_EXPIRED:
                    state.setValue(new State(State.Status.SIGNED_OUT, sent, error));
                    break;
                case VERSION_CONFLICT:
                    // Someone saved a newer version: keep the draft, change nothing (FR-067).
                    state.setValue(new State(State.Status.CONFLICT, sent, error));
                    break;
                default:
                    state.setValue(new State(State.Status.SAVE_FAILED, sent, error));
                    break;
            }
        });
    }

    /** Back to editing after the conflict dialog was dismissed without reloading. */
    public void dismissConflict() {
        State current = state.getValue();
        if (current != null && current.status == State.Status.CONFLICT && draft != null) {
            state.setValue(new State(State.Status.SAVE_FAILED, draft, current.error));
        }
    }

    @Override
    protected void onCleared() {
        cancel();
    }

    private void cancel() {
        if (inFlight != null) {
            inFlight.cancel();
            inFlight = null;
        }
    }
}
