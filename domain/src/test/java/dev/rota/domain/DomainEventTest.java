package dev.rota.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DomainEventTest {

    private static final Instant AT = Instant.parse("2026-11-30T09:00:00Z");

    @Test
    void rosterSolvedNamesItsAggregate() {
        DomainEvent event = new RosterSolved("r7", "mini", 0, 0, -25, 14, 0, AT);

        assertEquals("Roster", event.aggregateType());
        assertEquals("r7", event.aggregateId());
        assertEquals("RosterSolved", event.eventType());
        assertEquals(AT, event.occurredAt());
    }

    @Test
    void rosterRepairedCopiesChangedSeats() {
        List<String> changed = new ArrayList<>(List.of("S06#0"));
        RosterRepaired event = new RosterRepaired("r8", "sick", 0, 0, -1000, 0, changed, AT);
        changed.add("S07#0");

        assertEquals(List.of("S06#0"), event.changedSeatIds());
        assertEquals("RosterRepaired", event.eventType());
        assertEquals("r8", event.aggregateId());
    }

    @Test
    void negativeCountsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new RosterSolved("r1", "mini", 0, 0, 0, -1, 0, AT));
        assertThrows(IllegalArgumentException.class,
                () -> new RosterRepaired("r1", "sick", 0, 0, 0, -1, List.of(), AT));
    }
}
