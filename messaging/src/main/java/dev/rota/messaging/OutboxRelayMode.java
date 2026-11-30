package dev.rota.messaging;

import java.util.Locale;

/**
 * Which component publishes outbox rows to Kafka (property {@code rota.outbox.relay}, profile
 * {@code events}):
 * <ul>
 *   <li>{@link #POLLING}: the in-process {@link OutboxPollingLoop} (P10, ADR 0002). Default.</li>
 *   <li>{@link #CDC}: Debezium reads the table from the WAL (P11, ADR 0003); the poller stays off so
 *       no row is published twice.</li>
 * </ul>
 * The rows are written the same way in both modes; only the publisher differs.
 */
public enum OutboxRelayMode {
    POLLING,
    CDC;

    /** Parses {@code polling} / {@code cdc} (case-insensitive); anything else fails startup. */
    public static OutboxRelayMode parse(String value) {
        if (value == null || value.isBlank()) {
            return POLLING;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "polling" -> POLLING;
            case "cdc" -> CDC;
            default -> throw new IllegalArgumentException(
                    "rota.outbox.relay must be 'polling' or 'cdc', was '" + value + "'");
        };
    }
}
