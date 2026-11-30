package dev.rota.messaging;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One unpublished row of the {@code outbox} table (persistence V5), as the relay reads it. */
public record OutboxRecord(UUID id, String aggregateType, String aggregateId, String eventType, String payload,
                           Instant occurredAt, int attempts) {

    public OutboxRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
