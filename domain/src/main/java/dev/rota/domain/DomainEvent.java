package dev.rota.domain;

import java.time.Instant;

/**
 * Something that happened to an aggregate, recorded for other systems (P10). Pure Java: no
 * framework, no serialization concerns. Delivered through the transactional outbox
 * (ADR 0002): written in the same transaction as the change, published to Kafka afterwards.
 */
public sealed interface DomainEvent permits RosterSolved, RosterRepaired {

    /** Aggregate type, e.g. "Roster". */
    String aggregateType();

    /** Id of the aggregate the event is about (Kafka key: per-aggregate ordering). */
    String aggregateId();

    /** Stable event name, e.g. "RosterSolved". Consumers dispatch on it. */
    String eventType();

    Instant occurredAt();
}
