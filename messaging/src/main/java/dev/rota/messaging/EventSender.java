package dev.rota.messaging;

/**
 * Publishes one outbox record to the broker and returns only once the broker acknowledged it.
 * Any exception means "not published": the relay then increments {@code attempts} and keeps the
 * row unpublished.
 */
@FunctionalInterface
public interface EventSender {

    void send(OutboxRecord record) throws Exception;
}
