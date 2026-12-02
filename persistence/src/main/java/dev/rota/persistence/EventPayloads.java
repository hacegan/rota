package dev.rota.persistence;

import dev.rota.domain.DomainEvent;
import dev.rota.domain.RosterRepaired;
import dev.rota.domain.RosterSolved;

import java.util.List;
import java.util.UUID;

/**
 * JSON payload of an outbox row (column {@code payload}, jsonb), and the Kafka message value.
 * Envelope fields first ({@code eventId}, {@code eventType}, {@code aggregateType},
 * {@code aggregateId}, {@code occurredAt} as ISO-8601 UTC), then the event's own fields.
 * Hand-written (no Jackson) so the format does not depend on the Jackson version (QUESTIONS P09 J1).
 * Consumers deduplicate on {@code eventId} (delivery is at-least-once).
 * Public since P15: the saga module emits RosterRepaired directly to Kafka in the same format.
 */
public final class EventPayloads {

    private EventPayloads() {
    }

    public static String toJson(UUID eventId, DomainEvent event) {
        StringBuilder json = new StringBuilder(256).append('{');
        field(json, "eventId", eventId.toString());
        field(json, "eventType", event.eventType());
        field(json, "aggregateType", event.aggregateType());
        field(json, "aggregateId", event.aggregateId());
        field(json, "occurredAt", event.occurredAt().toString());
        switch (event) {
            case RosterSolved e -> {
                field(json, "rosterId", e.rosterId());
                field(json, "fixture", e.fixture());
                number(json, "hardScore", e.hardScore());
                number(json, "mediumScore", e.mediumScore());
                number(json, "softScore", e.softScore());
                number(json, "assignedSeats", e.assignedSeats());
                number(json, "unassignedSeats", e.unassignedSeats());
            }
            case RosterRepaired e -> {
                field(json, "rosterId", e.rosterId());
                field(json, "fixture", e.fixture());
                number(json, "hardScore", e.hardScore());
                number(json, "mediumScore", e.mediumScore());
                number(json, "softScore", e.softScore());
                number(json, "unassignedSeats", e.unassignedSeats());
                array(json, "changedSeatIds", e.changedSeatIds());
            }
        }
        json.setLength(json.length() - 1); // drop the trailing comma
        return json.append('}').toString();
    }

    private static void field(StringBuilder json, String name, String value) {
        quote(json, name).append(':');
        quote(json, value).append(',');
    }

    private static void number(StringBuilder json, String name, long value) {
        quote(json, name).append(':').append(value).append(',');
    }

    private static void array(StringBuilder json, String name, List<String> values) {
        quote(json, name).append(":[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            quote(json, values.get(i));
        }
        json.append("],");
    }

    static StringBuilder quote(StringBuilder json, String value) {
        json.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                case '\b' -> json.append("\\b");
                case '\f' -> json.append("\\f");
                default -> {
                    if (c < 0x20) {
                        json.append(String.format("\\u%04x", (int) c));
                    } else {
                        json.append(c);
                    }
                }
            }
        }
        return json.append('"');
    }
}
