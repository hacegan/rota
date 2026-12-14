package dev.rota.saga;

import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.domain.RosterAssignment;
import dev.rota.domain.SchedulingProblem;
import dev.rota.domain.SickCall;
import dev.rota.domain.TimeRange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P28: the publish-repair orchestration with its two collaborators mocked (Mockito, no Spring, no Docker).
 * {@link PublishRepairSteps} does the outside-world work (solver, Kafka, MongoDB) and {@link SagaStore} is
 * the JDBC step history; the orchestrator's job is the order of those calls and, on a failure, which
 * compensations run and in which order. SagaApiTest proves the same flow end to end with real containers.
 */
@ExtendWith(MockitoExtension.class)
class PublishRepairSagaTest {

    private static final String SAGA = "saga-1";
    private static final Instant NOW = Instant.parse("2026-11-23T03:41:00Z");
    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
    private static final TimeRange MONDAY_EARLY = new TimeRange(
            Instant.parse("2026-11-23T04:00:00Z"), Instant.parse("2026-11-23T12:00:00Z"));
    private static final PublishRepairSteps.RepairInput INPUT = new PublishRepairSteps.RepairInput("sick",
            new SchedulingProblem(ZONE, List.of(), List.of()), List.of(new RosterAssignment("S06", 0, "E2")),
            new SickCall("E2", MONDAY_EARLY, MONDAY_EARLY.start()));
    private static final RosterPlan PLAN = new RosterPlan(new RosterPlan.ScoreSummary(0, 0, -1000),
            List.of(new RosterPlan.Assignment("S06#0", MONDAY_EARLY, "cashier", "E3")), List.of(),
            List.of(new RosterPlan.Change("S06#0", "E2", "E3", RosterPlan.Change.Kind.REASSIGNED)), List.of("S01#0"));
    private static final Roster ROSTER = new Roster("r5", "sick", Roster.Operation.REPAIR, ZONE, PLAN);

    @Mock
    private SagaStore store;
    @Mock
    private PublishRepairSteps steps;

    private PublishRepairSaga saga;

    @BeforeEach
    void setUp() {
        saga = new PublishRepairSaga(store, steps, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void stepsUpToPersistSucceed() {
        when(steps.loadDossier("sick")).thenReturn(INPUT);
        when(steps.validateRepair(INPUT)).thenReturn(PLAN);
        when(steps.persistReadModel(SAGA, INPUT, PLAN)).thenReturn(ROSTER);
    }

    @Test
    void happyPathRunsEveryStepInOrderAndCompensatesNothing() {
        stepsUpToPersistSucceed();
        when(steps.emitRosterRepaired(ROSTER)).thenReturn("event-1");

        saga.run(SAGA, "sick");

        InOrder order = inOrder(store, steps);
        order.verify(store).stepStarted(SAGA, SagaStep.LOAD_DOSSIER, NOW);
        order.verify(steps).loadDossier("sick");
        order.verify(store).stepCompleted(eq(SAGA), eq(SagaStep.LOAD_DOSSIER), anyString(), eq(NOW));
        order.verify(store).stepStarted(SAGA, SagaStep.VALIDATE_REPAIR, NOW);
        order.verify(steps).validateRepair(INPUT);
        order.verify(store).holdPins(SAGA, List.of("S01#0"), NOW);
        order.verify(store).stepCompleted(eq(SAGA), eq(SagaStep.VALIDATE_REPAIR), anyString(), eq(NOW));
        order.verify(store).stepStarted(SAGA, SagaStep.PERSIST_READ_MODEL, NOW);
        order.verify(steps).persistReadModel(SAGA, INPUT, PLAN);
        order.verify(store).attachRoster(SAGA, "r5", NOW);
        order.verify(store).stepStarted(SAGA, SagaStep.EMIT_ROSTER_REPAIRED, NOW);
        order.verify(steps).emitRosterRepaired(ROSTER);
        order.verify(store).stepCompleted(SAGA, SagaStep.EMIT_ROSTER_REPAIRED, "RosterRepaired event-1 sent", NOW);
        order.verify(store).stepStarted(SAGA, SagaStep.MARK_PUBLISHED, NOW);
        order.verify(steps).markPublished(SAGA, ROSTER);
        order.verify(store).status(SAGA, PublishRepairSaga.COMPLETED, null, NOW);

        verify(store, never()).stepFailed(any(), any(), any(), any());
        verify(store, never()).stepCompensated(any(), any(), anyBoolean(), any(), any());
        verify(store, never()).releasePins(any(), any());
        verify(steps, never()).compensateReadModel(any());
    }

    @Test
    void failedEmitCompensatesTheCompletedStepsNewestFirst() {
        stepsUpToPersistSucceed();
        when(steps.emitRosterRepaired(ROSTER)).thenThrow(new IllegalStateException("broker not reachable"));
        when(store.releasePins(SAGA, NOW)).thenReturn(List.of("S01#0"));

        saga.run(SAGA, "sick");

        InOrder order = inOrder(store, steps);
        order.verify(store).stepFailed(SAGA, SagaStep.EMIT_ROSTER_REPAIRED,
                "IllegalStateException: broker not reachable", NOW);
        order.verify(store).status(eq(SAGA), eq(PublishRepairSaga.COMPENSATING), startsWith("EMIT_ROSTER_REPAIRED failed"), eq(NOW));
        order.verify(steps).compensateReadModel(SAGA);
        order.verify(store).stepCompensated(eq(SAGA), eq(SagaStep.PERSIST_READ_MODEL), eq(true), anyString(), eq(NOW));
        order.verify(store).releasePins(SAGA, NOW);
        order.verify(store).stepCompensated(SAGA, SagaStep.VALIDATE_REPAIR, true, "pins released: [S01#0]", NOW);
        order.verify(store).stepCompensated(eq(SAGA), eq(SagaStep.LOAD_DOSSIER), eq(true), anyString(), eq(NOW));
        order.verify(store).status(SAGA, PublishRepairSaga.COMPENSATED, null, NOW);

        verify(steps, never()).markPublished(any(), any());
        verify(store, never()).stepCompensated(eq(SAGA), eq(SagaStep.EMIT_ROSTER_REPAIRED), anyBoolean(), any(), any());
        verify(store, never()).stepCompensated(eq(SAGA), eq(SagaStep.MARK_PUBLISHED), anyBoolean(), any(), any());
        verify(store, never()).status(eq(SAGA), eq(PublishRepairSaga.COMPLETED), any(), any());
    }

    @Test
    void aFailedCompensationIsRecordedAndTheRestStillRun() {
        stepsUpToPersistSucceed();
        when(steps.emitRosterRepaired(ROSTER)).thenThrow(new IllegalStateException("broker not reachable"));
        doThrow(new IllegalStateException("mongo down")).when(steps).compensateReadModel(SAGA);

        saga.run(SAGA, "sick");

        InOrder order = inOrder(store, steps);
        order.verify(store).stepCompensated(SAGA, SagaStep.PERSIST_READ_MODEL, false, "IllegalStateException: mongo down", NOW);
        order.verify(store).releasePins(SAGA, NOW);
        order.verify(store).stepCompensated(eq(SAGA), eq(SagaStep.VALIDATE_REPAIR), eq(true), anyString(), eq(NOW));
        order.verify(store).stepCompensated(eq(SAGA), eq(SagaStep.LOAD_DOSSIER), eq(true), anyString(), eq(NOW));
        order.verify(store).status(SAGA, PublishRepairSaga.COMPENSATION_FAILED, null, NOW);
        verify(store, never()).status(eq(SAGA), eq(PublishRepairSaga.COMPENSATED), any(), any());
    }

    @Test
    void anInfeasibleRepairStopsBeforeAnythingIsWritten() {
        when(steps.loadDossier("sick")).thenReturn(INPUT);
        when(steps.validateRepair(INPUT)).thenThrow(new IllegalStateException("repair is infeasible: hard score -1"));

        saga.run(SAGA, "sick");

        verify(store).stepFailed(SAGA, SagaStep.VALIDATE_REPAIR, "IllegalStateException: repair is infeasible: hard score -1", NOW);
        verify(store, never()).holdPins(any(), any(), any());
        verify(steps, never()).persistReadModel(any(), any(), any());
        verify(steps, never()).emitRosterRepaired(any());
        verify(steps, never()).compensateReadModel(any());
        verify(store).stepCompensated(eq(SAGA), eq(SagaStep.LOAD_DOSSIER), eq(true), anyString(), eq(NOW));
        verify(store).status(SAGA, PublishRepairSaga.COMPENSATED, null, NOW);
    }

    @Test
    void sagaRunNeverThrowsForAStepFailure() {
        when(steps.loadDossier("sick")).thenThrow(new IllegalArgumentException("fixture unreadable"));

        saga.run(SAGA, "sick"); // must return normally: the failure is state, not an exception

        verify(store).stepFailed(SAGA, SagaStep.LOAD_DOSSIER, "IllegalArgumentException: fixture unreadable", NOW);
        verify(store, never()).stepCompensated(any(), any(), anyBoolean(), any(), any());
        verify(store).status(SAGA, PublishRepairSaga.COMPENSATED, null, NOW);
        verify(steps, never()).validateRepair(any());
        verify(store, never()).status(eq(SAGA), eq(PublishRepairSaga.COMPLETED), isNull(), any());
    }
}
