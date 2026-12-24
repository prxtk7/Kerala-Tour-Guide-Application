package com.keralaexplorer.app.ui.catalogue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** Client rules for {@code q} (TECHNICAL_DESIGN §C7.2). */
public class SearchTextTest {

    @Test
    public void normalise_trimsAndCollapsesWhitespace() {
        assertEquals("fort kochi", SearchText.normalise("  fort \t  kochi \n"));
        assertEquals("", SearchText.normalise("   "));
    }

    @Test
    public void validate_appliesLengthAndTermLimits() {
        assertNull(SearchText.validate(""));
        assertEquals(SearchText.Problem.TOO_SHORT, SearchText.validate("a"));
        assertNull(SearchText.validate("ab"));
        assertNull(SearchText.validate("one two three four five"));
        assertEquals(SearchText.Problem.TOO_MANY_TERMS, SearchText.validate("a1 b2 c3 d4 e5 f6"));
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 101; i++) {
            longText.append('x');
        }
        assertEquals(SearchText.Problem.TOO_LONG, SearchText.validate(longText.toString()));
        // Malayalam is matched unchanged by the server; two code points are enough here.
        assertNull(SearchText.validate("കോ"));
    }

    @Test
    public void serverCodes_map() {
        assertEquals(SearchText.Problem.TOO_SHORT, SearchText.fromServerCode("QUERY_TOO_SHORT"));
        assertEquals(SearchText.Problem.TOO_MANY_TERMS, SearchText.fromServerCode("TOO_MANY_TERMS"));
        assertNull(SearchText.fromServerCode("UNKNOWN_DISTRICT"));
    }
}
