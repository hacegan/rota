package dev.rota.messaging;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Polling outbox relay (ADR 0002). One {@link #publishBatch()} = one database transaction:
 * <ol>
 *   <li>lock up to {@code batchSize} unpublished rows, oldest first, skipping rows another relay
 *       has locked ({@code FOR UPDATE SKIP LOCKED}), so concurrent relays never take the same row;</li>
 *   <li>for each row in order: publish, then mark it published;</li>
 *   <li>on the first failure: increment that row's {@code attempts}, leave it unpublished and stop
 *       the batch (later rows of the same roster must not overtake it);</li>
 *   <li>commit (releases the locks).</li>
 * </ol>
 * Delivery is at-least-once: a crash between publish and commit republishes the row on the next
 * poll. Consumers deduplicate on the {@code eventId} header/payload field.
 */
public final class OutboxRelay {

    static final String SELECT_BATCH = "select id, aggregate_type, aggregate_id, event_type, payload::text as payload, "
            + "occurred_at, attempts from outbox where published_at is null "
            + "order by occurred_at, id limit ? for update skip locked";
    static final String MARK_PUBLISHED = "update outbox set published_at = now() where id = ?";
    static final String COUNT_FAILURE = "update outbox set attempts = attempts + 1 where id = ?";

    private static final System.Logger LOG = System.getLogger(OutboxRelay.class.getName());

    private static final RowMapper<OutboxRecord> ROW = (rs, rowNum) -> new OutboxRecord(
            rs.getObject("id", UUID.class),
            rs.getString("aggregate_type"),
            rs.getString("aggregate_id"),
            rs.getString("event_type"),
            rs.getString("payload"),
            rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
            rs.getInt("attempts"));

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final EventSender sender;
    private final int batchSize;

    public OutboxRelay(DataSource dataSource, PlatformTransactionManager transactionManager, EventSender sender,
                       int batchSize) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be at least 1");
        }
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource, "dataSource"));
        this.transactions = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
        this.sender = Objects.requireNonNull(sender, "sender");
        this.batchSize = batchSize;
    }

    /** Result of one batch: rows published, rows that failed (0 or 1: the batch stops at a failure). */
    public record BatchResult(int published, int failed) {
    }

    public BatchResult publishBatch() {
        BatchResult result = transactions.execute(status -> {
            List<OutboxRecord> batch = jdbc.query(SELECT_BATCH, ROW, batchSize);
            int published = 0;
            for (OutboxRecord record : batch) {
                try {
                    sender.send(record);
                } catch (Exception e) {
                    if (e instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    jdbc.update(COUNT_FAILURE, record.id());
                    LOG.log(System.Logger.Level.WARNING, "outbox publish failed for {0} {1} (attempt {2}): {3}",
                            record.eventType(), record.id(), record.attempts() + 1, e.toString());
                    return new BatchResult(published, 1);
                }
                jdbc.update(MARK_PUBLISHED, record.id());
                published++;
            }
            return new BatchResult(published, 0);
        });
        return result == null ? new BatchResult(0, 0) : result;
    }

    public int batchSize() {
        return batchSize;
    }
}
