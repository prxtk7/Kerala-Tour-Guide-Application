package com.keralaexplorer.app.ui.itinerary;

/**
 * Approximate direct distance (FR-041 prototype form; TECHNICAL_DESIGN §C8.1): the great-circle
 * (haversine) distance between two coordinates. It is a straight line, not a road distance: no
 * circuity factor is applied and no travel time is derived from it.
 */
public final class DirectDistance {

    /** Mean Earth radius (IUGG), metres. */
    static final double EARTH_RADIUS_M = 6_371_008.8;

    private DirectDistance() {
    }

    /** Great-circle distance in whole metres. */
    public static int meters(double fromLat, double fromLon, double toLat, double toLon) {
        double phi1 = Math.toRadians(fromLat);
        double phi2 = Math.toRadians(toLat);
        double dPhi = Math.toRadians(toLat - fromLat);
        double dLambda = Math.toRadians(toLon - fromLon);
        double a = Math.sin(dPhi / 2) * Math.sin(dPhi / 2)
                + Math.cos(phi1) * Math.cos(phi2) * Math.sin(dLambda / 2) * Math.sin(dLambda / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return (int) Math.round(EARTH_RADIUS_M * c);
    }
}
