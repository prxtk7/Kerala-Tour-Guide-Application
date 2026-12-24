package com.keralaexplorer.app.ui.itinerary;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.model.DestinationMarker;
import com.keralaexplorer.app.data.model.GenerateItineraryRequest;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.data.model.Preferences;
import com.keralaexplorer.app.data.repository.CatalogueRepository;
import com.keralaexplorer.app.data.repository.ItineraryRepository;
import com.keralaexplorer.app.data.repository.PreferencesRepository;
import com.keralaexplorer.app.data.result.AppError;
import com.keralaexplorer.app.data.selection.SelectionStore;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import okhttp3.ResponseBody;
import retrofit2.Call;

/**
 * The itinerary request form (FR-050; J-3). Pre-fills pace and daily hours from the user's
 * preferences ({@code GET /users/me/preferences}) and the destinations from the selection held on
 * the device, named from {@code GET /destinations/markers}; generation is
 * {@code POST /itineraries/generate}. The answers live here, so they survive rotation.
 */
public class ItineraryFormViewModel extends ViewModel {

    /** Trip dates are Kerala dates (NFR-020). */
    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    /** Immutable screen state. */
    public static final class State {
        public enum Status {
            LOADING, LOAD_FAILED, EDITING, GENERATING, GENERATE_FAILED, GENERATED, SIGNED_OUT
        }

        @NonNull
        public final Status status;
        @Nullable
        public final ItineraryForm form;
        /** Problems to show; empty until the user first tries to generate. */
        @NonNull
        public final Set<ItineraryForm.Problem> problems;
        /** Selected destinations left out because they are no longer listed. */
        public final int leftOut;
        @Nullable
        public final AppError error;
        /** The new itinerary's ID once generated. */
        public final long itineraryId;

        State(@NonNull Status status, @Nullable ItineraryForm form,
              @NonNull Set<ItineraryForm.Problem> problems, int leftOut,
              @Nullable AppError error, long itineraryId) {
            this.status = status;
            this.form = form == null ? null : form.copy();
            this.problems = problems.isEmpty() ? Collections.emptySet()
                    : Collections.unmodifiableSet(EnumSet.copyOf(problems));
            this.leftOut = leftOut;
            this.error = error;
            this.itineraryId = itineraryId;
        }

        public boolean isEditable() {
            return form != null && (status == Status.EDITING || status == Status.GENERATE_FAILED);
        }
    }

    /** A selected destination that can be the start point. */
    public static final class Place {
        @NonNull
        public final String name;
        public final double latitude;
        public final double longitude;

        Place(@NonNull String name, double latitude, double longitude) {
            this.name = name;
            this.latitude = latitude;
            this.longitude = longitude;
        }
    }

    private final PreferencesRepository preferencesRepository;
    private final CatalogueRepository catalogueRepository;
    private final ItineraryRepository itineraryRepository;
    private final SelectionStore selection;
    private final String defaultTitle;
    private final MutableLiveData<State> state = new MutableLiveData<>(new State(
            State.Status.LOADING, null, Collections.emptySet(), 0, null, 0));
    private final List<Call<ResponseBody>> inFlight = new ArrayList<>();

    private boolean started;
    private int generation;
    @Nullable
    private ItineraryForm form;
    private boolean showProblems;
    @NonNull
    private Set<ItineraryForm.Problem> serverProblems = EnumSet.noneOf(ItineraryForm.Problem.class);
    private int leftOut;
    /**
     * Selected IDs that were not among the listed destinations when the form loaded, so the
     * form leaves them out of the request (they cannot be planned: DESTINATION_INACTIVE).
     */
    @NonNull
    private List<Long> leftOutIds = Collections.emptyList();
    @NonNull
    private List<Place> places = Collections.emptyList();
    /** Coordinates of the selected destinations, from the markers (FR-041). */
    @NonNull
    private Map<Long, double[]> coordinates = Collections.emptyMap();
    // Results of the current load.
    @Nullable
    private Preferences loadedPreferences;
    @Nullable
    private List<DestinationMarker> loadedMarkers;
    @Nullable
    private AppError loadError;

    public ItineraryFormViewModel() {
        this(AppContainer.get().getPreferencesRepository(),
                AppContainer.get().getCatalogueRepository(),
                AppContainer.get().getItineraryRepository(),
                AppContainer.get().getSelectionStore(), "");
    }

    ItineraryFormViewModel(@NonNull PreferencesRepository preferencesRepository,
                           @NonNull CatalogueRepository catalogueRepository,
                           @NonNull ItineraryRepository itineraryRepository,
                           @NonNull SelectionStore selection, @NonNull String defaultTitle) {
        this.preferencesRepository = preferencesRepository;
        this.catalogueRepository = catalogueRepository;
        this.itineraryRepository = itineraryRepository;
        this.selection = selection;
        this.defaultTitle = defaultTitle;
    }

    @NonNull
    public LiveData<State> getState() {
        return state;
    }

    @NonNull
    public static LocalDate today() {
        return LocalDate.now(IST);
    }

    /** Loads once; later calls (rotation) do nothing. */
    public void startIfNeeded(@NonNull String title) {
        if (started) {
            return;
        }
        started = true;
        load(title);
    }

    /** Loads preferences and destination names together; retry calls it again. */
    public void load(@NonNull String title) {
        cancel();
        if (!itineraryRepository.hasSession()) {
            publish(State.Status.SIGNED_OUT, AppError.sessionExpired());
            return;
        }
        int request = ++generation;
        loadedPreferences = null;
        loadedMarkers = null;
        loadError = null;
        form = null;
        publish(State.Status.LOADING, null);
        inFlight.add(preferencesRepository.getPreferences(result -> {
            if (request != generation) {
                return;
            }
            if (result.isSuccess()) {
                loadedPreferences = result.getValue();
            } else if (loadError == null
                    || result.getError().getKind() == AppError.Kind.SESSION_EXPIRED) {
                loadError = result.getError();
            }
            finishLoad(title);
        }));
        inFlight.add(catalogueRepository.getMarkers(result -> {
            if (request != generation) {
                return;
            }
            if (result.isSuccess()) {
                loadedMarkers = result.getValue();
            } else if (loadError == null) {
                loadError = result.getError();
            }
            finishLoad(title);
        }));
    }

    private void finishLoad(@NonNull String title) {
        if (loadError != null) {
            publish(loadError.getKind() == AppError.Kind.SESSION_EXPIRED
                    ? State.Status.SIGNED_OUT : State.Status.LOAD_FAILED, loadError);
            return;
        }
        if (loadedPreferences == null || loadedMarkers == null) {
            return;
        }
        inFlight.clear();
        Map<Long, String> names = new HashMap<>();
        Map<Long, DestinationMarker> byId = new HashMap<>();
        for (DestinationMarker marker : loadedMarkers) {
            names.put(marker.getId(), marker.getName());
            byId.put(marker.getId(), marker);
        }
        List<Long> ids = selection.getIds();
        List<Place> candidates = new ArrayList<>();
        Map<Long, double[]> points = new HashMap<>();
        List<Long> missingIds = new ArrayList<>();
        for (Long id : ids) {
            DestinationMarker marker = byId.get(id);
            if (marker == null) {
                missingIds.add(id);
            } else {
                candidates.add(new Place(marker.getName(), marker.getLatitude(),
                        marker.getLongitude()));
                points.put(id, new double[] {marker.getLatitude(), marker.getLongitude()});
            }
        }
        coordinates = Collections.unmodifiableMap(points);
        ItineraryForm next = ItineraryForm.fromPreferences(
                title.isEmpty() ? defaultTitle : title, loadedPreferences, today());
        next.setDestinations(ids, names);
        form = next;
        leftOut = missingIds.size();
        leftOutIds = Collections.unmodifiableList(missingIds);
        places = Collections.unmodifiableList(candidates);
        showProblems = false;
        serverProblems = EnumSet.noneOf(ItineraryForm.Problem.class);
        publish(State.Status.EDITING, null);
    }

    /** Selected destinations with coordinates, as start-point choices. */
    @NonNull
    public List<Place> getPlaces() {
        return places;
    }

    /**
     * Approximate direct distance (FR-041) from the form's start point to destination {@code id},
     * in metres; {@code null} until a start point is chosen or when the destination has no
     * coordinates.
     */
    @Nullable
    public Integer directDistanceMeters(@NonNull ItineraryForm form, long id) {
        Double lat = form.getStartLatitude();
        Double lon = form.getStartLongitude();
        double[] point = coordinates.get(id);
        if (lat == null || lon == null || point == null) {
            return null;
        }
        return DirectDistance.meters(lat, lon, point[0], point[1]);
    }

    // ------------------------------------------------------------------ edits

    /** Applies one change to the form and re-checks it. */
    public void edit(@NonNull FormEdit edit) {
        State current = state.getValue();
        if (form == null || current == null || !current.isEditable()) {
            return;
        }
        edit.apply(form);
        // A change may fix what the server reported; the device checks again on generate.
        serverProblems.clear();
        publish(current.status == State.Status.GENERATE_FAILED ? State.Status.EDITING
                : current.status, null);
    }

    /** One change to the form. */
    public interface FormEdit {
        void apply(@NonNull ItineraryForm form);
    }

    /** Checks the form and, when it is valid, generates the itinerary. */
    public void generate() {
        State current = state.getValue();
        if (form == null || current == null || !current.isEditable()) {
            return;
        }
        showProblems = true;
        serverProblems.clear();
        if (!form.problems(today()).isEmpty()) {
            publish(State.Status.EDITING, null);
            return;
        }
        int request = ++generation;
        GenerateItineraryRequest body = form.toRequest();
        // Snapshot, taken as generation begins, of the selected IDs this request uses up: the
        // destinations it sends and those the form left out because they are no longer listed.
        // Only these leave the selection, and only once the itinerary is saved; a destination
        // selected after this point stays selected.
        Set<Long> release = new LinkedHashSet<>();
        for (GenerateItineraryRequest.Destination destination : body.getDestinations()) {
            release.add(destination.getDestinationId());
        }
        release.addAll(leftOutIds);
        publish(State.Status.GENERATING, null);
        inFlight.add(itineraryRepository.generate(body, result -> {
            if (request != generation) {
                return;
            }
            inFlight.clear();
            if (result.isSuccess()) {
                ItineraryResponse itinerary = result.getValue();
                // POST /itineraries/generate saves the itinerary before it answers (FR-055), so
                // a successful response with an ID means it is stored on the server. Removing
                // the IDs touches only the selection on this device, never the itinerary.
                if (itinerary.getId() > 0) {
                    selection.removeAll(release);
                }
                state.setValue(new State(State.Status.GENERATED, form, Collections.emptySet(),
                        leftOut, null, itinerary.getId()));
                return;
            }
            AppError error = result.getError();
            if (error.getKind() == AppError.Kind.SESSION_EXPIRED) {
                publish(State.Status.SIGNED_OUT, error);
                return;
            }
            if (error.getKind() == AppError.Kind.VALIDATION_ERROR) {
                for (AppError.FieldError detail : error.getFieldErrors()) {
                    ItineraryForm.Problem problem =
                            ItineraryForm.problemForServerCode(detail.getField(), detail.getCode());
                    if (problem != null) {
                        serverProblems.add(problem);
                    }
                }
            }
            publish(State.Status.GENERATE_FAILED, error);
        }));
    }

    private void publish(@NonNull State.Status status, @Nullable AppError error) {
        Set<ItineraryForm.Problem> problems = EnumSet.noneOf(ItineraryForm.Problem.class);
        if (form != null && showProblems) {
            problems.addAll(form.problems(today()));
        }
        problems.addAll(serverProblems);
        state.setValue(new State(status, form, problems, leftOut, error, 0));
    }

    /**
     * Leaving the screen cancels the calls on this device only. A generate request the server
     * has already received may still finish and save the itinerary; the selection is then kept,
     * because no successful response arrives here (the screen warns before leaving).
     */
    @Override
    protected void onCleared() {
        cancel();
    }

    private void cancel() {
        for (Call<ResponseBody> call : new LinkedHashSet<>(inFlight)) {
            call.cancel();
        }
        inFlight.clear();
    }
}
