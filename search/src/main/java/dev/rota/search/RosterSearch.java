package dev.rota.search;

import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Search projection: roster documents in Elasticsearch, built by PostgreSQL as JSON.
 *
 * <ul>
 *   <li>Event path: an event for roster X re-reads X's committed state (roster + assignment rows,
 *       written in the same transaction as the outbox row, so they exist before the event) and
 *       PUTs the document with id X. Redelivery overwrites the same id: never a duplicate.</li>
 *   <li>Reindex: drops the index and bulk-loads one document per read_roster row (P12 read model),
 *       with that roster's assignments.</li>
 * </ul>
 * Neither the events nor read_roster carry employees or times, so both paths join the assignment
 * rows (QUESTIONS P13 Y2).
 */
public class RosterSearch {

    /*
     * Both queries embed the same lateral subquery: the roster's assignments as document fields. Times
     * are written as UTC with seconds (2026-11-23T05:00:00Z), the same form utc(..) uses in queries,
     * so neither side depends on the session time zone.
     * The SQL is spelled out as constant text, not assembled with String.formatted (Sonar S2077): only
     * the roster id varies, and it is a bind parameter. SearchQueryTest checks that the two subqueries
     * stay identical apart from the outer roster id column.
     */

    /** One roster document from the write side; the single parameter is the roster id. */
    static final String DOC_FROM_WRITE_SIDE = """
            select (jsonb_build_object(
                    'rosterId', r.id,
                    'fixture', r.fixture,
                    'lastEventType', case r.operation when 'REPAIR' then 'RosterRepaired' else 'RosterSolved' end,
                    'score', jsonb_build_object('hard', r.hard_score, 'medium', r.medium_score, 'soft', r.soft_score))
                    || x.doc)::text
            from roster r cross join lateral (
                select jsonb_build_object(
                        'assignments', coalesce(jsonb_agg(jsonb_build_object('seatId', a.seat_id, 'employeeId', a.employee_id,
                                'skill', a.skill,
                                'start', to_char(a.start_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                                'end', to_char(a.end_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'))
                                order by a.position), '[]'::jsonb),
                        'employeeIds', coalesce(jsonb_agg(distinct a.employee_id), '[]'::jsonb),
                        'periodStart', to_char(min(a.start_at) at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                        'periodEnd', to_char(max(a.end_at) at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')) as doc
                from assignment a where a.roster_id = r.id) x
            where r.id = ?""";

    /** One bulk "index" action + document per read_roster row, as NDJSON (without the final newline). */
    static final String BULK_FROM_READ_MODEL = """
            select count(*), coalesce(string_agg(
                    jsonb_build_object('index', jsonb_build_object('_id', rr.roster_id))::text || chr(10)
                    || (jsonb_build_object(
                            'rosterId', rr.roster_id,
                            'fixture', rr.fixture,
                            'lastEventType', rr.last_event_type,
                            'score', jsonb_build_object('hard', rr.hard_score, 'medium', rr.medium_score, 'soft', rr.soft_score))
                        || x.doc)::text,
                    chr(10) order by rr.roster_id), '')
            from read_roster rr cross join lateral (
                select jsonb_build_object(
                        'assignments', coalesce(jsonb_agg(jsonb_build_object('seatId', a.seat_id, 'employeeId', a.employee_id,
                                'skill', a.skill,
                                'start', to_char(a.start_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                                'end', to_char(a.end_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'))
                                order by a.position), '[]'::jsonb),
                        'employeeIds', coalesce(jsonb_agg(distinct a.employee_id), '[]'::jsonb),
                        'periodStart', to_char(min(a.start_at) at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                        'periodEnd', to_char(max(a.end_at) at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')) as doc
                from assignment a where a.roster_id = rr.roster_id) x""";

    /** Elasticsearch reply (filter_path=hits.total.value,hits.hits._source) → API JSON {total, rosters}. */
    static final String TO_RESPONSE = """
            select jsonb_build_object(
                    'total', coalesce((e.r->'hits'->'total'->>'value')::int, 0),
                    'rosters', coalesce((select jsonb_agg(h.value->'_source' order by h.ordinality)
                                         from jsonb_array_elements(e.r->'hits'->'hits') with ordinality h), '[]'::jsonb))::text
            from (select cast(? as jsonb) as r) e""";

    /** shortcut: one page of 50 hits, no paging; add from/size parameters when lists grow. */
    static final int PAGE_SIZE = 50;

    private static final System.Logger LOG = System.getLogger(RosterSearch.class.getName());

    private final JdbcTemplate jdbc;
    private final SearchIndex index;
    private volatile boolean indexReady;

    public RosterSearch(DataSource dataSource, SearchIndex index) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.index = index;
    }

    /**
     * Indexes the current state of one roster. Synchronized with {@link #reindex()} so an event
     * cannot recreate the index with a dynamic mapping while reindex has dropped it.
     * shortcut: the lock is per JVM; with several search instances run reindex while consumers are stopped.
     */
    public synchronized void onEvent(String rosterId) {
        if (rosterId == null || rosterId.isBlank()) {
            return;
        }
        Optional<String> document = jdbc.query(DOC_FROM_WRITE_SIDE, (rs, row) -> rs.getString(1), rosterId)
                .stream().findFirst();
        if (document.isEmpty()) {
            LOG.log(System.Logger.Level.WARNING, "no stored roster " + rosterId + "; event not indexed");
            return;
        }
        ensureIndex();
        index.put(rosterId, document.get());
    }

    /** Drops the index and rebuilds it from the read model. Returns the number of documents indexed. */
    public synchronized int reindex() {
        index.deleteIndex();
        indexReady = false;
        ensureIndex();
        // shortcut: the whole read model goes in one bulk request; batch by roster_id ranges when it grows large
        Bulk bulk = jdbc.queryForObject(BULK_FROM_READ_MODEL, (rs, row) -> new Bulk(rs.getInt(1), rs.getString(2)));
        if (bulk != null && bulk.count() > 0) {
            index.bulk(bulk.ndjson() + "\n");
        }
        return bulk == null ? 0 : bulk.count();
    }

    /** Search; all criteria optional (none = all rosters). Returns the API JSON {total, rosters}. */
    public String search(String q, String employeeId, OffsetDateTime from, OffsetDateTime to) {
        ensureIndex();
        String reply = index.search(queryJson(q, employeeId, from, to, PAGE_SIZE));
        return jdbc.queryForObject(TO_RESPONSE, String.class, reply);
    }

    private void ensureIndex() {
        if (!indexReady) {
            index.ensureIndex();
            indexReady = true;
        }
    }

    /**
     * Query DSL as JSON. Employee and time criteria go into one nested query, so they must match
     * the same assignment: an assignment overlaps [from, to) when start &lt; to and end &gt; from.
     */
    static String queryJson(String q, String employeeId, OffsetDateTime from, OffsetDateTime to, int size) {
        List<String> filters = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            filters.add("{\"simple_query_string\":{\"query\":" + json(q)
                    + ",\"fields\":[\"rosterId\",\"fixture\",\"lastEventType\",\"employeeIds\"]}}");
        }
        List<String> assignment = new ArrayList<>();
        if (employeeId != null && !employeeId.isBlank()) {
            assignment.add("{\"term\":{\"assignments.employeeId\":" + json(employeeId) + "}}");
        }
        if (to != null) {
            assignment.add("{\"range\":{\"assignments.start\":{\"lt\":" + json(utc(to)) + "}}}");
        }
        if (from != null) {
            assignment.add("{\"range\":{\"assignments.end\":{\"gt\":" + json(utc(from)) + "}}}");
        }
        if (!assignment.isEmpty()) {
            filters.add("{\"nested\":{\"path\":\"assignments\",\"query\":{\"bool\":{\"filter\":["
                    + String.join(",", assignment) + "]}}}}");
        }
        return "{\"size\":" + size + ",\"sort\":[{\"rosterId\":\"asc\"}],\"query\":{\"bool\":{\"filter\":["
                + String.join(",", filters) + "]}}}";
    }

    /**
     * Query bound as UTC with seconds, e.g. {@code 2026-11-23T04:30:00Z} (Instant.toString), the same
     * form the documents use. OffsetDateTime.toString() drops zero seconds ("04:30Z") and keeps the
     * caller's offset, which depends on the Elasticsearch date parser being lenient.
     */
    static String utc(OffsetDateTime time) {
        return time.toInstant().toString();
    }

    /** JSON string literal; escapes quote, backslash and control characters (user input). */
    static String json(String value) {
        StringBuilder out = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    private record Bulk(int count, String ndjson) {
    }
}
