package com.keralaexplorer.app.ui.itinerary;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Approximate direct distance (FR-041; TECHNICAL_DESIGN §C8.1): great-circle, no circuity. */
public class DirectDistanceTest {

    @Test
    public void samePoint_isZero() {
        assertEquals(0, DirectDistance.meters(10.0, 76.3, 10.0, 76.3));
    }

    @Test
    public void tenthOfADegreeOfLatitude_isAbout11Km() {
        // 0.1° × π/180 × 6 371 008.8 m = 11 119.5 m: the straight line, nothing added.
        assertEquals(11_120, DirectDistance.meters(10.0, 76.3, 10.1, 76.3), 1);
    }

    @Test
    public void longitude_shrinksWithLatitude() {
        // 0.1° of longitude at 10° N ≈ 11 119.5 × cos 10° ≈ 10 950 m.
        assertEquals(10_950, DirectDistance.meters(10.0, 76.3, 10.0, 76.4), 2);
    }

    @Test
    public void isSymmetric() {
        assertEquals(DirectDistance.meters(9.5, 76.2, 10.8, 77.1),
                DirectDistance.meters(10.8, 77.1, 9.5, 76.2));
    }

    @Test
    public void isNeverMoreThanTheSumOfItsParts() {
        int direct = DirectDistance.meters(9.0, 76.0, 10.0, 77.0);
        int viaCorner = DirectDistance.meters(9.0, 76.0, 9.0, 77.0)
                + DirectDistance.meters(9.0, 77.0, 10.0, 77.0);
        assertEquals(true, direct < viaCorner);
    }
}
