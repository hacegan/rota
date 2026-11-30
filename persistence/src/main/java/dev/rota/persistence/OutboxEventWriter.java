package dev.rota.persistence;

import dev.rota.application.DomainEventPort;
import dev.rota.domain.DomainEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link DomainEventPort} that inserts the event into the {@code outbox} table (V5), in the
 * caller's transaction (profiles {@code postgres} + {@code events}). It refuses to write outside a
 * transaction: an outbox row committed on its own would be a dual write. JdbcTemplate uses the
 * same connection as the JPA roster write because JpaTransactionManager exposes it for the shared
 * DataSource (QUESTIONS.md P10 R4). Nothing here talks to Kafka.
 */
public final class OutboxEventWriter implements DomainEventPort {

    private static final String INSERT = "insert into outbox "
            + "(id, aggregate_type, aggregate_id, event_type, payload, occurred_at, attempts) "
            + "values (?, ?, ?, ?, cast(? as jsonb), ?, 0)";

    private final JdbcTemplate jdbc;
    private final Supplier<UUID> ids;

    public OutboxEventWriter(DataSource dataSource, Supplier<UUID> ids) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource, "dataSource"));
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    public OutboxEventWriter(DataSource dataSource) {
        this(dataSource, UUID::randomUUID);
    }

    @Override
    public void emit(DomainEvent event) {
        Objects.requireNonNull(event, "event");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("outbox write outside a transaction (would be a dual write): "
                    + event.eventType() + " " + event.aggregateId());
        }
        UUID id = ids.get();
        jdbc.update(INSERT, id, event.aggregateType(), event.aggregateId(), event.eventType(),
                EventPayloads.toJson(id, event), event.occurredAt().atOffset(ZoneOffset.UTC));
    }
}
