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

    /** Sonar S2077 fix: the SQL is constant text; the roster id is the only input and it is bound. */
    @Test
    void indexQueriesAreConstantWithOnlyTheRosterIdBound() {
        assertEquals(1, count(RosterSearch.DOC_FROM_WRITE_SIDE, '?'), "write side binds exactly the roster id");
        assertEquals(0, count(RosterSearch.BULK_FROM_READ_MODEL, '?'), "bulk reindex binds nothing");
        assertFalse(RosterSearch.DOC_FROM_WRITE_SIDE.contains("%"), "no format placeholder left");
        assertFalse(RosterSearch.BULK_FROM_READ_MODEL.contains("%"), "no format placeholder left");
        assertTrue(RosterSearch.DOC_FROM_WRITE_SIDE.strip().endsWith("where r.id = ?"), RosterSearch.DOC_FROM_WRITE_SIDE);
    }

    /** Both index paths must build the same document fields from the assignment rows. */
    @Test
    void writeSideAndBulkShareTheSameAssignmentSubquery() {
        String writeSide = lateral(RosterSearch.DOC_FROM_WRITE_SIDE).replace("a.roster_id = r.id", "a.roster_id = <id>");
        String bulk = lateral(RosterSearch.BULK_FROM_READ_MODEL).replace("a.roster_id = rr.roster_id", "a.roster_id = <id>");

        assertTrue(writeSide.contains("a.roster_id = <id>"), writeSide);
        assertEquals(writeSide, bulk);
    }

    private static String lateral(String sql) {
        int start = sql.indexOf("cross join lateral (");
        int end = sql.lastIndexOf(") x");
        assertTrue(start >= 0 && end > start, sql);
        return sql.substring(start, end).replaceAll("\\s+", " ");
    }

    private static long count(String text, char c) {
        return text.chars().filter(ch -> ch == c).count();
    }
}
