package com.keralaexplorer.app.data.repository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** "For you" (FR-024) and the category filter replace each other; other filters are kept. */
public class DestinationQueryTest {

    private static final List<String> PREFERRED = Arrays.asList("SYNTHETIC_A", "SYNTHETIC_B");

    @Test
    public void forYou_replacesTheCategoryFilter_andKeepsTextAndDistrict() {
        DestinationQuery query = new DestinationQuery("fort", "IDUKKI", "SYNTHETIC_C")
                .withForYou(PREFERRED);

        assertTrue(query.isForYou());
        assertNull(query.getCategoryCode());
        assertEquals(PREFERRED, query.categoryValues());
        assertEquals("fort", query.getText());
        assertEquals("IDUKKI", query.getDistrictCode());
        assertTrue(query.isNarrowed());
    }

    @Test
    public void choosingACategory_turnsForYouOff() {
        DestinationQuery query = DestinationQuery.ALL.withForYou(PREFERRED).withCategory("SYNTHETIC_C");

        assertFalse(query.isForYou());
        assertEquals(Collections.singletonList("SYNTHETIC_C"), query.categoryValues());
    }

    @Test
    public void textAndDistrictChanges_keepForYou() {
        DestinationQuery query = DestinationQuery.ALL.withForYou(PREFERRED)
                .withText("lake").withDistrict("WAYANAD");

        assertEquals(PREFERRED, query.getForYouCategoryCodes());
    }

    @Test
    public void emptyPreferredList_isOff_andNotNarrowed() {
        DestinationQuery query = DestinationQuery.ALL.withForYou(Collections.emptyList());

        assertFalse(query.isForYou());
        assertFalse(query.isNarrowed());
        assertTrue(query.categoryValues().isEmpty());
        assertEquals(DestinationQuery.ALL, query);
    }

    @Test
    public void equality_includesTheForYouSet() {
        assertEquals(DestinationQuery.ALL.withForYou(PREFERRED),
                DestinationQuery.ALL.withForYou(Arrays.asList("SYNTHETIC_A", "SYNTHETIC_B")));
        assertFalse(DestinationQuery.ALL.withForYou(PREFERRED)
                .equals(DestinationQuery.ALL.withForYou(Collections.singletonList("SYNTHETIC_A"))));
    }
}
