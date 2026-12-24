package com.keralaexplorer.app.ui.common;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Request / rationale / Settings decisions of TECHNICAL_DESIGN §A4.1 (VF-26). */
public class LocalNetworkPermissionTest {

    @Test
    public void entry_requestsOnlyWhenRequiredAndNotGranted() {
        assertEquals(LocalNetworkPermission.Action.REQUEST,
                LocalNetworkPermission.onEntry(true, false));
        assertEquals(LocalNetworkPermission.Action.NONE, LocalNetworkPermission.onEntry(true, true));
        // Release builds (not declared) and API < 37 never request.
        assertEquals(LocalNetworkPermission.Action.NONE, LocalNetworkPermission.onEntry(false, false));
    }

    @Test
    public void afterDenial_withRationale_offersExplanationAndReRequest() {
        assertEquals(LocalNetworkPermission.Action.SHOW_RATIONALE,
                LocalNetworkPermission.afterDenial(true, false, true, false));
    }

    @Test
    public void afterDenial_withoutRationale_fallsBackToSettings() {
        assertEquals(LocalNetworkPermission.Action.SHOW_SETTINGS_HINT,
                LocalNetworkPermission.afterDenial(true, false, false, false));
    }

    @Test
    public void afterDeniedReRequest_onlySettingsRemains_evenIfRationaleIsStillOffered() {
        assertEquals(LocalNetworkPermission.Action.SHOW_SETTINGS_HINT,
                LocalNetworkPermission.afterDenial(true, false, true, true));
    }

    @Test
    public void afterDenial_nothingWhenGrantedOrNotRequired() {
        assertEquals(LocalNetworkPermission.Action.NONE,
                LocalNetworkPermission.afterDenial(true, true, true, false));
        assertEquals(LocalNetworkPermission.Action.NONE,
                LocalNetworkPermission.afterDenial(false, false, false, true));
    }
}
