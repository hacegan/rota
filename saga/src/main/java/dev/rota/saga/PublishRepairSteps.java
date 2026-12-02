package dev.rota.saga;

import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.domain.RosterAssignment;
import dev.rota.domain.SchedulingProblem;
import dev.rota.domain.SickCall;

import java.util.List;

/**
 * The work of each publish-repair step and the compensations that touch the outside world.
 * {@link PublishRepairSaga} persists the step history and the pins; this interface does the work.
 */
public interface PublishRepairSteps {

    /** What LOAD_DOSSIER reads: the fixture's problem, published roster and sick call. */
    record RepairInput(String fixture, SchedulingProblem problem, List<RosterAssignment> published, SickCall sickCall) {

        public RepairInput {
            published = List.copyOf(published);
        }
    }

    RepairInput loadDossier(String fixture);

    /** Runs the repair (behind the solver bulkhead) and rejects a plan that is not publishable. */
    RosterPlan validateRepair(RepairInput input);

    /** Stores the repaired roster and writes the MongoDB repair dossier (status READY). */
    Roster persistReadModel(String sagaId, RepairInput input, RosterPlan plan);

    /** Sends RosterRepaired to Kafka; returns the event id. */
    String emitRosterRepaired(Roster roster);

    /** Marks the dossier PUBLISHED. */
    void markPublished(String sagaId, Roster roster);

    /** Compensation of PERSIST_READ_MODEL: marks the dossier COMPENSATED (nothing is deleted). */
    void compensateReadModel(String sagaId);
}
