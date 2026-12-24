package com.keralaexplorer.app.ui.map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.keralaexplorer.app.data.model.DestinationMarker;
import com.keralaexplorer.app.data.result.AppError;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** Map states: an empty catalogue keeps the map usable (FR-030). Synthetic data. */
public class MapMarkersStateTest {

    @Test
    public void emptyList_isEmpty_notError() {
        MapMarkersState state = MapMarkersState.of(Collections.emptyList());
        assertEquals(MapMarkersState.Status.EMPTY, state.getStatus());
        assertNull(state.getError());
    }

    @Test
    public void markers_areLoaded_andFindable() {
        MapMarkersState state = MapMarkersState.of(Arrays.asList(
                new DestinationMarker(1, "Synthetic A", 9.0, 76.0, null),
                new DestinationMarker(2, "Synthetic B", 9.1, 76.1, null)));
        assertEquals(MapMarkersState.Status.LOADED, state.getStatus());
        assertEquals("Synthetic B", state.find(2).getName());
        assertNull(state.find(3));
    }

    @Test
    public void failure_keepsTheError() {
        MapMarkersState state = MapMarkersState.failed(AppError.unreachable());
        assertEquals(MapMarkersState.Status.ERROR, state.getStatus());
        assertEquals(AppError.Kind.UNREACHABLE, state.getError().getKind());
        assertEquals(0, state.getMarkers().size());
    }
}
