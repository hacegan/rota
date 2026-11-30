package dev.rota.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** A published roster was repaired after a sick call and stored; lists the seats that changed. */
public record RosterRepaired(String rosterId, String fixture, long hardScore, long mediumScore, long softScore,
                             int unassignedSeats, List<String> changedSeatIds, Instant occurredAt)
        implements DomainEvent {

    public static final String TYPE = "RosterRepaired";

    public RosterRepaired {
        Objects.requireNonNull(rosterId, "rosterId");
        Objects.requireNonNull(fixture, "fixture");
        Objects.requireNonNull(occurredAt, "occurredAt");
        changedSeatIds = List.copyOf(changedSeatIds);
        if (unassignedSeats < 0) {
            throw new IllegalArgumentException("unassignedSeats must not be negative");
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
