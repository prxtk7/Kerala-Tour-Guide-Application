package com.keralaexplorer.app.ui.map;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.keralaexplorer.app.AppContainer;
import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.repository.CatalogueRepository;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import okhttp3.ResponseBody;
import retrofit2.Call;

/** Destination markers and category names for the map, across configuration changes. */
public class DestinationMapViewModel extends ViewModel {

    private final CatalogueRepository repository;
    private final MutableLiveData<MapMarkersState> state =
            new MutableLiveData<>(MapMarkersState.loading());
    private final MutableLiveData<Map<String, String>> categoryNames =
            new MutableLiveData<>(Collections.emptyMap());
    private final MutableLiveData<Long> selectedId = new MutableLiveData<>(null);

    @Nullable
    private Call<ResponseBody> inFlight;
    private boolean started;
    private boolean categoriesLoaded;

    public DestinationMapViewModel() {
        this(AppContainer.get().getCatalogueRepository());
    }

    DestinationMapViewModel(@NonNull CatalogueRepository repository) {
        this.repository = repository;
    }

    @NonNull
    public LiveData<MapMarkersState> getState() {
        return state;
    }

    /** Category code → display name; empty until categories are imported. */
    @NonNull
    public LiveData<Map<String, String>> getCategoryNames() {
        return categoryNames;
    }

    /** The destination whose summary card is shown, or {@code null}. */
    @NonNull
    public LiveData<Long> getSelectedId() {
        return selectedId;
    }

    public void startIfNeeded() {
        if (!started) {
            started = true;
            retry();
        }
    }

    /** Reloads markers (and category names if they failed). Main thread. */
    public void retry() {
        if (inFlight != null) {
            inFlight.cancel();
        }
        state.setValue(MapMarkersState.loading());
        inFlight = repository.getMarkers(result -> state.postValue(result.isSuccess()
                ? MapMarkersState.of(result.getValue())
                : MapMarkersState.failed(result.getError())));
        if (!categoriesLoaded) {
            repository.getCategories(result -> {
                if (result.isSuccess()) {
                    categoriesLoaded = true;
                    Map<String, String> names = new HashMap<>();
                    for (CodeName category : result.getValue()) {
                        names.put(category.getCode(), category.getName());
                    }
                    categoryNames.postValue(Collections.unmodifiableMap(names));
                }
            });
        }
    }

    public void select(@Nullable Long id) {
        selectedId.setValue(id);
    }

    @Override
    protected void onCleared() {
        if (inFlight != null) {
            inFlight.cancel();
            inFlight = null;
        }
    }
}
