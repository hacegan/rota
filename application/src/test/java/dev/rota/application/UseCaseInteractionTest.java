package dev.rota.application;

import dev.rota.domain.DomainEvent;
import dev.rota.domain.RosterAssignment;
import dev.rota.domain.RosterRepaired;
import dev.rota.domain.RosterSolved;
import dev.rota.domain.SchedulingProblem;
import dev.rota.domain.SickCall;
import dev.rota.domain.TimeRange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * P28: SolveRoster and RepairSickCall with every port mocked (Mockito, no Spring, no solver, no files).
 * The ports are the use cases' only collaborators, so mocks are the right tool here: they show the order
 * of the calls, the exact arguments, and what must NOT happen on each failure path. Values (problem,
 * plan, sick call, clock) are built for real. UseCasesTest and EventEmissionTest keep the fake-based
 * happy paths; this class adds interactions and failures.
 */
@ExtendWith(MockitoExtension.class)
class UseCaseInteractionTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
    private static final Instant NOW = Instant.parse("2026-11-23T03:40:00Z");
    private static final TimeRange MONDAY_EARLY = new TimeRange(
            Instant.parse("2026-11-23T04:00:00Z"), Instant.parse("2026-11-23T12:00:00Z"));
    private static final SchedulingProblem PROBLEM = new SchedulingProblem(ZONE, List.of(), List.of());
    private static final RosterPlan SOLVED = new RosterPlan(new RosterPlan.ScoreSummary(0, -480, -12),
            List.of(new RosterPlan.Assignment("S01#0", MONDAY_EARLY, "cashier", "E1")),
            List.of(new RosterPlan.UnassignedSeat("S02#0", MONDAY_EARLY, "barista", List.of("E1: rest"))),
            List.of(), List.of());
    private static final List<RosterAssignment> PUBLISHED = List.of(new RosterAssignment("S06", 0, "E2"));
    private static final SickCall SICK_CALL = new SickCall("E2", MONDAY_EARLY, MONDAY_EARLY.start());
    private static final RosterPlan REPAIRED = new RosterPlan(new RosterPlan.ScoreSummary(0, 0, -1000),
            List.of(new RosterPlan.Assignment("S06#0", MONDAY_EARLY, "cashier", "E3")), List.of(),
            List.of(new RosterPlan.Change("S06#0", "E2", "E3", RosterPlan.Change.Kind.REASSIGNED)), List.of("S01#0"));

    @Mock
    private FixturePort fixtures;
    @Mock
    private SchedulingPort scheduling;
    @Mock
    private RosterRepository rosters;
    @Mock
    private UnitOfWork unitOfWork;
    @Mock
    private DomainEventPort events;

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private SolveRoster solve;
    private RepairSickCall repair;

    @BeforeEach
    void setUp() {
        solve = new SolveRoster(fixtures, scheduling, rosters, unitOfWork, events, clock);
        repair = new RepairSickCall(fixtures, scheduling, rosters, unitOfWork, events, clock);
    }

    /** The mocked unit of work runs the work it is given, as the real ones do. */
    private void unitOfWorkRunsTheWork() {
        when(unitOfWork.run(any())).thenAnswer(call -> call.<Supplier<?>>getArgument(0).get());
    }

    // --- SolveRoster ------------------------------------------------------------------------------

    @Test
    void solveCallsThePortsInOrderAndEmitsTheScoreOfThePlan() {
        when(fixtures.problem("mini")).thenReturn(PROBLEM);
        when(scheduling.solve(PROBLEM)).thenReturn(SOLVED);
        when(rosters.nextId()).thenReturn("r7");
        unitOfWorkRunsTheWork();

        Roster roster = solve.solve("mini");

        InOrder order = inOrder(fixtures, scheduling, rosters, unitOfWork, events);
        order.verify(fixtures).problem("mini");
        order.verify(scheduling).solve(same(PROBLEM));
        order.verify(rosters).nextId();
        order.verify(unitOfWork).run(any());
        order.verify(rosters).save(roster);
        ArgumentCaptor<DomainEvent> event = ArgumentCaptor.forClass(DomainEvent.class);
        order.verify(events).emit(event.capture());
        verifyNoMoreInteractions(fixtures, scheduling, rosters, unitOfWork, events);

        assertEquals(new RosterSolved("r7", "mini", 0, -480, -12, 1, 1, NOW), event.getValue());
        assertEquals(new Roster("r7", "mini", Roster.Operation.SOLVE, ZONE, SOLVED), roster);
    }

    @Test
    void solveRejectsAnUnknownFixtureWithoutTouchingAnyPort() {
        assertThrows(UnknownFixtureException.class, () -> solve.solve("sick"));
        assertThrows(UnknownFixtureException.class, () -> solve.solve("../fixtures/mini"));
        assertThrows(UnknownFixtureException.class, () -> solve.solve(null));

        verifyNoInteractions(fixtures, scheduling, rosters, unitOfWork, events);
    }

    @Test
    void solverFailureStoresNothingAndEmitsNothing() {
        when(fixtures.problem("tight")).thenReturn(PROBLEM);
        when(scheduling.solve(PROBLEM)).thenThrow(new SolverBusyException("solver pool full"));

        assertThrows(SolverBusyException.class, () -> solve.solve("tight"));

        verify(rosters, never()).nextId();
        verifyNoInteractions(unitOfWork, events);
        verify(rosters, never()).save(any());
    }

    @Test
    void failedSaveAbortsBeforeTheEventIsEmitted() {
        when(fixtures.problem("mini")).thenReturn(PROBLEM);
        when(scheduling.solve(PROBLEM)).thenReturn(SOLVED);
        when(rosters.nextId()).thenReturn("r8");
        unitOfWorkRunsTheWork();
        doThrow(new StorageUnavailableException("roster store down", new IllegalStateException("db")))
                .when(rosters).save(any());

        assertThrows(StorageUnavailableException.class, () -> solve.solve("mini"));

        verify(unitOfWork).run(any());
        verifyNoInteractions(events);
    }

    @Test
    void failedEmitPropagatesOutOfTheUnitOfWork() {
        when(fixtures.problem("mini")).thenReturn(PROBLEM);
        when(scheduling.solve(PROBLEM)).thenReturn(SOLVED);
        when(rosters.nextId()).thenReturn("r9");
        unitOfWorkRunsTheWork();
        IllegalStateException outboxDown = new IllegalStateException("outbox insert failed");
        doThrow(outboxDown).when(events).emit(any());

        // The exception leaves the unit of work, so a transactional implementation rolls the save back.
        assertSame(outboxDown, assertThrows(IllegalStateException.class, () -> solve.solve("mini")));
        verify(rosters).save(any());
        verify(unitOfWork).run(any());
    }

    // --- RepairSickCall ---------------------------------------------------------------------------

    @Test
    void repairHandsTheLoadedFixtureToTheSolverUnchangedAndEmitsTheChangedSeats() {
        when(fixtures.problem("sick")).thenReturn(PROBLEM);
        when(fixtures.publishedRoster("sick")).thenReturn(PUBLISHED);
        when(fixtures.sickCall("sick")).thenReturn(SICK_CALL);
        when(scheduling.repair(PROBLEM, PUBLISHED, SICK_CALL)).thenReturn(REPAIRED);
        when(rosters.nextId()).thenReturn("r3");
        unitOfWorkRunsTheWork();

        Roster roster = repair.repair("sick");

        InOrder order = inOrder(fixtures, scheduling, rosters, unitOfWork, events);
        order.verify(fixtures).problem("sick");
        order.verify(fixtures).publishedRoster("sick");
        order.verify(fixtures).sickCall("sick");
        order.verify(scheduling).repair(same(PROBLEM), same(PUBLISHED), same(SICK_CALL));
        order.verify(rosters).nextId();
        order.verify(unitOfWork).run(any());
        order.verify(rosters).save(roster);
        ArgumentCaptor<DomainEvent> event = ArgumentCaptor.forClass(DomainEvent.class);
        order.verify(events).emit(event.capture());
        verify(scheduling, never()).solve(any());
        verifyNoMoreInteractions(fixtures, scheduling, rosters, unitOfWork, events);

        assertEquals(new RosterRepaired("r3", "sick", 0, 0, -1000, 0, List.of("S06#0"), NOW), event.getValue());
        assertEquals(Roster.Operation.REPAIR, roster.operation());
        assertSame(REPAIRED, roster.plan());
    }

    @Test
    void repairRejectsAFixtureWithoutASickCallWithoutTouchingAnyPort() {
        assertThrows(UnknownFixtureException.class, () -> repair.repair("mini"));
        assertThrows(UnknownFixtureException.class, () -> repair.repair(""));

        verifyNoInteractions(fixtures, scheduling, rosters, unitOfWork, events);
    }

    @Test
    void unreadableSickCallNeverReachesTheSolver() {
        when(fixtures.problem("sick")).thenReturn(PROBLEM);
        when(fixtures.publishedRoster("sick")).thenReturn(PUBLISHED);
        when(fixtures.sickCall("sick")).thenThrow(new IllegalArgumentException("sick-call.json: bad date"));

        assertThrows(IllegalArgumentException.class, () -> repair.repair("sick"));

        verifyNoInteractions(scheduling, unitOfWork, events);
        verify(rosters, never()).save(any());
    }

    @Test
    void repairSolverFailureStoresNothingAndEmitsNothing() {
        when(fixtures.problem("sick")).thenReturn(PROBLEM);
        when(fixtures.publishedRoster("sick")).thenReturn(PUBLISHED);
        when(fixtures.sickCall("sick")).thenReturn(SICK_CALL);
        when(scheduling.repair(PROBLEM, PUBLISHED, SICK_CALL)).thenThrow(new SolverBusyException("not ready in time"));

        assertThrows(SolverBusyException.class, () -> repair.repair("sick"));

        verifyNoInteractions(rosters, unitOfWork, events);
    }
}
