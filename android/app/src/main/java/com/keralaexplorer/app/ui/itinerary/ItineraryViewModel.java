package com.keralaexplorer.app.ui.itinerary;

import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.R;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.data.repository.ItineraryRepository;
import com.keralaexplorer.app.data.result.AppError;

import okhttp3.ResponseBody;
import retrofit2.Call;

/** One saved itinerary (FR-061): load, rename (FR-062) and delete (FR-065). */
public class ItineraryViewModel extends ViewModel {

    /** Immutable screen state. */
    public static final class State {
        public enum Status { LOADING, CONTENT, ERROR, SIGNED_OUT, DELETED }

        @NonNull
        public final Status status;
        @Nullable
        public final ItineraryResponse itinerary;
        @Nullable
        public final AppError error;
        /** A rename or delete is in flight. */
        public final boolean busy;

        State(@NonNull Status status, @Nullable ItineraryResponse itinerary,
              @Nullable AppError error, boolean busy) {
            this.status = status;
            this.itinerary = itinerary;
            this.error = error;
            this.busy = busy;
        }
    }

    /** A message for a Snackbar: a string resource or an error. */
    public static final class Message {
        public final int textRes;
        @Nullable
        public final AppError error;

        Message(int textRes, @Nullable AppError error) {
            this.textRes = textRes;
            this.error = error;
        }
    }

    private final ItineraryRepository repository;
    private final MutableLiveData<State> state =
            new MutableLiveData<>(new State(State.Status.LOADING, null, null, false));
    private final MutableLiveData<OneShot<Message>> messages = new MutableLiveData<>();
    private long itineraryId;
    @Nullable
    private Call<ResponseBody> inFlight;

    public ItineraryViewModel() {
        this(AppContainer.get().getItineraryRepository());
    }

    ItineraryViewModel(@NonNull ItineraryRepository repository) {
        this.repository = repository;
    }

    @NonNull
    public LiveData<State> getState() {
        return state;
    }

    @NonNull
    public LiveData<OneShot<Message>> getMessages() {
        return messages;
    }

    /** Loads once per ID; later calls (rotation) do nothing. */
    public void startIfNeeded(long id) {
        if (itineraryId == id) {
            return;
        }
        itineraryId = id;
        load();
    }

    /** Loads the latest saved version, e.g. after the schedule was edited. */
    public void load() {
        cancel();
        if (!repository.hasSession()) {
            publish(new State(State.Status.SIGNED_OUT, null, AppError.sessionExpired(), false));
            return;
        }
        State current = state.getValue();
        ItineraryResponse shown = current == null ? null : current.itinerary;
        // Keep showing the itinerary while it reloads; show progress on first load only.
        publish(shown == null ? new State(State.Status.LOADING, null, null, false)
                : new State(State.Status.CONTENT, shown, null, true));
        inFlight = repository.get(itineraryId, result -> {
            inFlight = null;
            if (result.isSuccess()) {
                publish(new State(State.Status.CONTENT, result.getValue(), null, false));
            } else {
                fail(result.getError(), null);
            }
        });
    }

    /** {@code PATCH}: the version is unchanged, so a concurrent schedule edit is unaffected. */
    public void rename(@NonNull String title) {
        ItineraryResponse shown = shown();
        String trimmed = title.trim();
        if (shown == null || trimmed.isEmpty() || trimmed.length() > ItineraryForm.MAX_TITLE_LENGTH
                || isBusy()) {
            return;
        }
        publish(new State(State.Status.CONTENT, shown, null, true));
        inFlight = repository.rename(itineraryId, trimmed, result -> {
            inFlight = null;
            if (result.isSuccess()) {
                publish(new State(State.Status.CONTENT, result.getValue(), null, false));
                messages.setValue(new OneShot<>(new Message(R.string.itinerary_renamed, null)));
            } else {
                fail(result.getError(), shown);
            }
        });
    }

    public void delete() {
        ItineraryResponse shown = shown();
        if (shown == null || isBusy()) {
            return;
        }
        publish(new State(State.Status.CONTENT, shown, null, true));
        inFlight = repository.delete(itineraryId, result -> {
            inFlight = null;
            if (result.isSuccess()
                    || result.getError().getKind() == AppError.Kind.ITINERARY_NOT_FOUND) {
                // Already gone counts as deleted: nothing remains to show.
                publish(new State(State.Status.DELETED, null, null, false));
            } else {
                fail(result.getError(), shown);
            }
        });
    }

    /**
     * Session expiry routes to login; a missing itinerary replaces the screen; other errors keep
     * what is shown and report the error, or show the error state when nothing is shown yet.
     */
    private void fail(@NonNull AppError error, @Nullable ItineraryResponse shown) {
        if (error.getKind() == AppError.Kind.SESSION_EXPIRED) {
            publish(new State(State.Status.SIGNED_OUT, null, error, false));
            return;
        }
        ItineraryResponse current = shown != null ? shown : shown();
        if (current == null || error.getKind() == AppError.Kind.ITINERARY_NOT_FOUND) {
            publish(new State(State.Status.ERROR, null, error, false));
            return;
        }
        publish(new State(State.Status.CONTENT, current, null, false));
        messages.setValue(new OneShot<>(new Message(0, error)));
    }

    @Nullable
    private ItineraryResponse shown() {
        State current = state.getValue();
        return current == null ? null : current.itinerary;
    }

    private boolean isBusy() {
        State current = state.getValue();
        return current != null && current.busy;
    }

    private void publish(@NonNull State value) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            state.setValue(value);
        } else {
            state.postValue(value);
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
