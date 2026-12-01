package dev.rota.projection;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The read side in PostgreSQL (V6): {@code processed_event} + {@code read_roster}, plain JDBC.
 * The event JSON is parsed by PostgreSQL (jsonb operators), so this module needs no JSON library and
 * reads exactly the envelope + fields the outbox wrote (persistence EventPayloads).
 */
public class ReadRosterStore {

    /** Event types that change read_roster; any other type is only recorded as processed. */
    static final Set<String> PROJECTED_TYPES = Set.of("RosterSolved", "RosterRepaired");

    /** Idempotency gate: returns the row only when this event id was not seen before. */
    static final String MARK_PROCESSED = """
            insert into processed_event (event_id, event_type, aggregate_id, processed_at)
            select cast(coalesce(?, e.p->>'eventId') as uuid), coalesce(?, e.p->>'eventType'),
                   coalesce(e.p->>'aggregateId', e.p->>'rosterId'), now()
            from (select cast(? as jsonb) as p) e
            on conflict (event_id) do nothing
            returning event_id::text, event_type, aggregate_id""";

    /** Newest event wins: an older event (redelivered late) never overwrites a newer row. */
    static final String UPSERT_READ_ROSTER = """
            insert into read_roster as r (roster_id, fixture, last_event_type, hard_score, medium_score, soft_score,
                    assigned_seats, unassigned_seats, changed_seat_ids, last_event_id, occurred_at, events_applied, updated_at)
            select coalesce(e.p->>'rosterId', e.p->>'aggregateId'), e.p->>'fixture', ?,
                   (e.p->>'hardScore')::bigint, (e.p->>'mediumScore')::bigint, (e.p->>'softScore')::bigint,
                   (e.p->>'assignedSeats')::integer, (e.p->>'unassignedSeats')::integer, e.p->'changedSeatIds',
                   cast(? as uuid), (e.p->>'occurredAt')::timestamptz, 1, now()
            from (select cast(? as jsonb) as p) e
            on conflict (roster_id) do update set
                fixture = excluded.fixture,
                last_event_type = excluded.last_event_type,
                hard_score = excluded.hard_score,
                medium_score = excluded.medium_score,
                soft_score = excluded.soft_score,
                assigned_seats = coalesce(excluded.assigned_seats, r.assigned_seats),
                unassigned_seats = excluded.unassigned_seats,
                changed_seat_ids = excluded.changed_seat_ids,
                last_event_id = excluded.last_event_id,
                occurred_at = excluded.occurred_at,
                events_applied = r.events_applied + 1,
                updated_at = now()
            where r.occurred_at <= excluded.occurred_at""";

    /** The read model as API JSON (rota.yaml schema ReadRoster), built by PostgreSQL. */
    static final String FIND_JSON = """
            select jsonb_build_object(
                    'rosterId', roster_id,
                    'fixture', fixture,
                    'lastEventType', last_event_type,
                    'score', jsonb_build_object('hard', hard_score, 'medium', medium_score, 'soft', soft_score,
                                                'feasible', hard_score = 0),
                    'assignedSeats', assigned_seats,
                    'unassignedSeats', unassigned_seats,
                    'changedSeatIds', coalesce(changed_seat_ids, '[]'::jsonb),
                    'lastEventId', last_event_id,
                    'occurredAt', occurred_at,
                    'eventsApplied', events_applied,
                    'updatedAt', updated_at)::text
            from read_roster where roster_id = ?""";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public ReadRosterStore(DataSource dataSource, PlatformTransactionManager transactionManager) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /**
     * Records the event and updates read_roster in one transaction. Empty when the event id was
     * already processed (duplicate delivery: a no-op). {@code eventId} / {@code eventType} come from
     * the Kafka headers; null falls back to the payload envelope.
     */
    public Optional<ProcessedEvent> apply(String eventId, String eventType, String payload) {
        return transactions.execute(status -> {
            List<ProcessedEvent> marked = jdbc.query(MARK_PROCESSED,
                    (rs, row) -> new ProcessedEvent(rs.getString(1), rs.getString(2), rs.getString(3)),
                    eventId, eventType, payload);
            if (marked.isEmpty()) {
                return Optional.empty();
            }
            ProcessedEvent event = marked.get(0);
            if (PROJECTED_TYPES.contains(event.eventType())) {
                jdbc.update(UPSERT_READ_ROSTER, event.eventType(), event.eventId(), payload);
            }
            return Optional.of(event);
        });
    }

    /** The read model as JSON text, or empty when no event for this roster was projected yet. */
    public Optional<String> findJson(String rosterId) {
        return jdbc.query(FIND_JSON, (rs, row) -> rs.getString(1), rosterId).stream().findFirst();
    }

    /** An event id seen for the first time (row of processed_event). */
    public record ProcessedEvent(String eventId, String eventType, String aggregateId) {
    }
}
