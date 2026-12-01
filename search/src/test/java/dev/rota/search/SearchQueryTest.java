package dev.rota.search;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Query DSL built from user input (no Docker): structure and escaping. */
class SearchQueryTest {

    @Test
    void noCriteriaMatchesAll() {
        assertEquals("{\"size\":50,\"sort\":[{\"rosterId\":\"asc\"}],\"query\":{\"bool\":{\"filter\":[]}}}",
                RosterSearch.queryJson(null, null, null, null, 50));
    }

    @Test
    void employeeAndRangeShareOneNestedQuery() {
        String query = RosterSearch.queryJson(null, "E1", OffsetDateTime.parse("2026-11-23T08:00+03:00"),
                OffsetDateTime.parse("2026-11-23T10:00+03:00"), 50);

        assertEquals(1, query.split("\"nested\"", -1).length - 1, query);
        assertTrue(query.contains("{\"term\":{\"assignments.employeeId\":\"E1\"}}"), query);
        // overlap: start < to and end > from
        // bounds normalized to UTC with seconds, the same form the documents use
        assertTrue(query.contains("{\"range\":{\"assignments.start\":{\"lt\":\"2026-11-23T07:00:00Z\"}}}"), query);
        assertTrue(query.contains("{\"range\":{\"assignments.end\":{\"gt\":\"2026-11-23T05:00:00Z\"}}}"), query);
    }

    @Test
    void userInputIsEscaped() {
        String query = RosterSearch.queryJson("a\"b\\c\n", "E\"1", null, null, 10);

        assertTrue(query.contains("\"query\":\"a\\\"b\\\\c\\n\""), query);
        assertTrue(query.contains("\"assignments.employeeId\":\"E\\\"1\""), query);
        assertFalse(query.contains("E\"1"), "raw quote must not reach the JSON: " + query);
    }

    @Test
    void controlCharactersAreUnicodeEscaped() {
        assertEquals("\"x\\u0001y\"", RosterSearch.json("x\u0001y"));
    }
}
