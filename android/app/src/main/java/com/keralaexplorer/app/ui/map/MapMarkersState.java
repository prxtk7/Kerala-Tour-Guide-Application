package com.keralaexplorer.app.ui.map;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.model.DestinationMarker;
import com.keralaexplorer.app.data.result.AppError;

import java.util.Collections;
import java.util.List;

/** Immutable state of the destination markers shown on the map (FR-030). */
public final class MapMarkersState {

    public enum Status {
        LOADING,
        /** At least one marker. */
        LOADED,
        /** The catalogue has no active destinations; the map stays usable. */
        EMPTY,
        /** Markers could not be loaded; retry available. */
        ERROR
    }

    @NonNull
    private final Status status;
    @NonNull
    private final List<DestinationMarker> markers;
    @Nullable
    private final AppError error;

    private MapMarkersState(@NonNull Status status, @NonNull List<DestinationMarker> markers,
                            @Nullable AppError error) {
        this.status = status;
        this.markers = Collections.unmodifiableList(markers);
        this.error = error;
    }

    @NonNull
    public static MapMarkersState loading() {
        return new MapMarkersState(Status.LOADING, Collections.emptyList(), null);
    }

    @NonNull
    public static MapMarkersState of(@NonNull List<DestinationMarker> markers) {
        return new MapMarkersState(markers.isEmpty() ? Status.EMPTY : Status.LOADED, markers, null);
    }

    @NonNull
    public static MapMarkersState failed(@NonNull AppError error) {
        return new MapMarkersState(Status.ERROR, Collections.emptyList(), error);
    }

    @NonNull
    public Status getStatus() {
        return status;
    }

    @NonNull
    public List<DestinationMarker> getMarkers() {
        return markers;
    }

    @Nullable
    public AppError getError() {
        return error;
    }

    /** The marker with {@code id}, or {@code null}. */
    @Nullable
    public DestinationMarker find(long id) {
        for (DestinationMarker marker : markers) {
            if (marker.getId() == id) {
                return marker;
            }
        }
        return null;
    }
}
