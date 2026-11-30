package dev.rota.application;

import dev.rota.domain.DomainEvent;

/**
 * Emits domain events. Implementations must take part in the caller's {@link UnitOfWork}: the
 * PostgreSQL outbox writer inserts the event row in the same transaction as the roster write, so
 * there is never a roster without its event or an event without its roster (no dual write).
 * Nothing here talks to a broker; publishing is the outbox relay's job (ADR 0002).
 */
public interface DomainEventPort {

    void emit(DomainEvent event);

    /** Drops events. Default profile (no profile "events"): behaviour as before P10. */
    static DomainEventPort discard() {
        return event -> {
        };
    }
}
