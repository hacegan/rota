package dev.rota.application;

import dev.rota.domain.DomainEvent;
import dev.rota.domain.RosterAssignment;
import dev.rota.domain.RosterRepaired;
import dev.rota.domain.RosterSolved;
import dev.rota.domain.SchedulingProblem;
import dev.rota.domain.SickCall;
import dev.rota.domain.TimeRange;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P10: the use cases store the roster and emit its event inside one unit of work. */
class EventEmissionTest {

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
    private static final TimeRange SLOT = new TimeRange(Instant.parse("2026-11-23T05:00:00Z"),
            Instant.parse("2026-11-23T11:00:00Z"));

    /** Journal of what happened, in order, including unit-of-work boundaries. */
    private final List<String> journal = new ArrayList<>();
    private final List<DomainEvent> emitted = new ArrayList<>();

    private final UnitOfWork unitOfWork = new UnitOfWork() {
        @Override
        public <T> T run(Supplier<T> work) {
            journal.add("begin");
            T result = work.get();
            journal.add("commit");
            return result;
        }
    };
    private final DomainEventPort events = event -> {
        journal.add("emit:" + event.eventType());
        emitted.add(event);
    };
    private final RosterRepository rosters = new RosterRepository() {
        private int next = 1;

        @Override
        public String nextId() {
            return "r" + next++;
        }

        @Override
        public void save(Roster roster) {
            journal.add("save:" + roster.id());
        }

        @Override
        public Optional<Roster> findById(String id) {
            return Optional.empty();
        }
    };
    private final FixturePort fixtures = new FixturePort() {
        @Override
        public SchedulingProblem problem(String fixture) {
            return new SchedulingProblem(ZONE, List.of(), List.of());
        }

        @Override
        public List<RosterAssignment> publishedRoster(String fixture) {
            return List.of(new RosterAssignment("S06", 0, "E2"));
        }

        @Override
        public SickCall sickCall(String fixture) {
            return new SickCall("E2", SLOT, SLOT.start());
        }
    };
    private final SchedulingPort scheduling = new SchedulingPort() {
        @Override
        public RosterPlan solve(SchedulingProblem problem) {
            return new RosterPlan(new RosterPlan.ScoreSummary(0, -360, -25),
                    List.of(new RosterPlan.Assignment("S01#0", SLOT, "barista", "E1")),
                    List.of(new RosterPlan.UnassignedSeat("S14#0", SLOT, "cashier", List.of("E1: no"))),
                    List.of(), List.of());
        }

        @Override
        public RosterPlan repair(SchedulingProblem problem, List<RosterAssignment> published, SickCall sickCall) {
            return new RosterPlan(new RosterPlan.ScoreSummary(0, 0, -1000),
                    List.of(new RosterPlan.Assignment("S06#0", SLOT, "cashier", "E3")), List.of(),
                    List.of(new RosterPlan.Change("S06#0", "E2", "E3", RosterPlan.Change.Kind.REASSIGNED)),
                    List.of());
        }
    };
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void solveSavesAndEmitsInsideOneUnitOfWork() {
        new SolveRoster(fixtures, scheduling, rosters, unitOfWork, events, clock).solve("tight");

        assertEquals(List.of("begin", "save:r1", "emit:RosterSolved", "commit"), journal);
        assertEquals(List.of(new RosterSolved("r1", "tight", 0, -360, -25, 1, 1, NOW)), emitted);
    }

    @Test
    void repairSavesAndEmitsChangedSeatsInsideOneUnitOfWork() {
        new RepairSickCall(fixtures, scheduling, rosters, unitOfWork, events, clock).repair("sick");

        assertEquals(List.of("begin", "save:r1", "emit:RosterRepaired", "commit"), journal);
        assertEquals(List.of(new RosterRepaired("r1", "sick", 0, 0, -1000, 0, List.of("S06#0"), NOW)), emitted);
    }

    @Test
    void failingEmitAbortsTheUnitOfWork() {
        DomainEventPort failing = event -> {
            throw new IllegalStateException("outbox unavailable");
        };
        SolveRoster solve = new SolveRoster(fixtures, scheduling, rosters, unitOfWork, failing, clock);

        assertThrows(IllegalStateException.class, () -> solve.solve("mini"));
        assertTrue(journal.contains("begin"));
        assertTrue(!journal.contains("commit"), "must not commit a roster whose event could not be written");
    }

    @Test
    void legacyConstructorsDiscardEvents() {
        Roster roster = new SolveRoster(fixtures, scheduling, rosters).solve("mini");

        assertEquals("r1", roster.id());
        assertEquals(List.of("save:r1"), journal);
        assertTrue(emitted.isEmpty());
    }
}
