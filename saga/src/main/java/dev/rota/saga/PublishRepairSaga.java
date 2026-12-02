package dev.rota.saga;

import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

/**
 * Orchestrator of the publish-repair saga. Runs the {@link SagaStep}s in order and persists each
 * one (RUNNING, then COMPLETED or FAILED). When a step fails, every completed step is compensated,
 * newest first, and the saga ends COMPENSATED (or COMPENSATION_FAILED if a compensation failed too).
 *
 * <p>Compensation only marks state and releases pins: the roster row, the dossier, fixtures and
 * volumes are never deleted.
 */
public final class PublishRepairSaga {

    public static final String RUNNING = "RUNNING";
    public static final String COMPLETED = "COMPLETED";
    public static final String COMPENSATING = "COMPENSATING";
    public static final String COMPENSATED = "COMPENSATED";
    public static final String COMPENSATION_FAILED = "COMPENSATION_FAILED";

    private final SagaStore store;
    private final PublishRepairSteps steps;
    private final Clock clock;

    public PublishRepairSaga(SagaStore store, PublishRepairSteps steps, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.steps = Objects.requireNonNull(steps, "steps");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Data handed from step to step within one run. */
    private static final class Context {
        PublishRepairSteps.RepairInput input;
        RosterPlan plan;
        Roster roster;
    }

    /** Runs a saga already created with {@link SagaStore#create}. Never throws for a step failure. */
    public void run(String sagaId, String fixture) {
        Deque<SagaStep> completed = new ArrayDeque<>();
        Context context = new Context();
        SagaStep current = null;
        try {
            for (SagaStep step : SagaStep.values()) {
                current = step;
                store.stepStarted(sagaId, step, now());
                String detail = execute(step, sagaId, fixture, context);
                store.stepCompleted(sagaId, step, detail, now());
                completed.push(step);
            }
            store.status(sagaId, COMPLETED, null, now());
        } catch (RuntimeException e) {
            String error = describe(e);
            store.stepFailed(sagaId, current, error, now());
            store.status(sagaId, COMPENSATING, current + " failed: " + error, now());
            boolean clean = true;
            while (!completed.isEmpty()) {
                SagaStep step = completed.pop();
                try {
                    store.stepCompensated(sagaId, step, true, compensate(step, sagaId, context), now());
                } catch (RuntimeException c) {
                    clean = false;
                    store.stepCompensated(sagaId, step, false, describe(c), now());
                }
            }
            store.status(sagaId, clean ? COMPENSATED : COMPENSATION_FAILED, null, now());
        }
    }

    private String execute(SagaStep step, String sagaId, String fixture, Context context) {
        return switch (step) {
            case LOAD_DOSSIER -> {
                context.input = steps.loadDossier(fixture);
                yield "published seats " + context.input.published().size() + ", sick employee "
                        + context.input.sickCall().employeeId();
            }
            case VALIDATE_REPAIR -> {
                context.plan = steps.validateRepair(context.input);
                store.holdPins(sagaId, context.plan.pinnedSeatIds(), now());
                yield "hard " + context.plan.score().hard() + ", changes " + context.plan.changes().size()
                        + ", pinned seats held " + context.plan.pinnedSeatIds().size();
            }
            case PERSIST_READ_MODEL -> {
                context.roster = steps.persistReadModel(sagaId, context.input, context.plan);
                store.attachRoster(sagaId, context.roster.id(), now());
                yield "roster " + context.roster.id() + " stored, dossier READY";
            }
            case EMIT_ROSTER_REPAIRED -> "RosterRepaired " + steps.emitRosterRepaired(context.roster) + " sent";
            case MARK_PUBLISHED -> {
                steps.markPublished(sagaId, context.roster);
                yield "dossier PUBLISHED";
            }
        };
    }

    private String compensate(SagaStep step, String sagaId, Context context) {
        return switch (step) {
            case LOAD_DOSSIER -> "nothing to undo (read only)";
            case VALIDATE_REPAIR -> "pins released: " + store.releasePins(sagaId, now());
            case PERSIST_READ_MODEL -> {
                steps.compensateReadModel(sagaId);
                yield "dossier marked COMPENSATED; roster " + context.roster.id() + " kept";
            }
            // shortcut: a sent event cannot be retracted; publish a compensating event when consumers need it
            case EMIT_ROSTER_REPAIRED -> "RosterRepaired already sent; not retracted";
            case MARK_PUBLISHED -> "nothing to undo";
        };
    }

    private Instant now() {
        return clock.instant();
    }

    private static String describe(RuntimeException e) {
        String text = e.getClass().getSimpleName() + ": " + e.getMessage();
        return text.length() > 1000 ? text.substring(0, 1000) : text;
    }
}
