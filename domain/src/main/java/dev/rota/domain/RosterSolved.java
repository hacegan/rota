package dev.rota.domain;

import java.time.Instant;
import java.util.Objects;

/** A roster was solved from scratch and stored. Counts and scores only; the roster is read via the API. */
public record RosterSolved(String rosterId, String fixture, long hardScore, long mediumScore, long softScore,
                           int assignedSeats, int unassignedSeats, Instant occurredAt) implements DomainEvent {

    public static final String TYPE = "RosterSolved";

    public RosterSolved {
        Objects.requireNonNull(rosterId, "rosterId");
        Objects.requireNonNull(fixture, "fixture");
        Objects.requireNonNull(occurredAt, "occurredAt");
        if (assignedSeats < 0 || unassignedSeats < 0) {
            throw new IllegalArgumentException("seat counts must not be negative");
        }
    }

    @Override
    public String aggregateType() {
        return "Roster";
    }

    @Override
    public String aggregateId() {
        return rosterId;
    }

    @Override
    public String eventType() {
        return TYPE;
    }
}
