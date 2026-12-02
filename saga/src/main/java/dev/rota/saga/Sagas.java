package dev.rota.saga;

import dev.rota.application.RepairSickCall;
import dev.rota.application.UnknownFixtureException;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;

/** What the saga endpoints call: start a publish-repair saga in the background, read a saga. */
public final class Sagas {

    public static final String PUBLISH_REPAIR = "publish-repair";

    private final SagaStore store;
    private final PublishRepairSaga publishRepair;
    private final Executor executor;
    private final Clock clock;

    public Sagas(SagaStore store, PublishRepairSaga publishRepair, Executor executor, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.publishRepair = Objects.requireNonNull(publishRepair, "publishRepair");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Validates the fixture like the synchronous repair, records the saga as RUNNING, then runs it. */
    public String startPublishRepair(String fixture) {
        if (fixture == null || !RepairSickCall.FIXTURES.contains(fixture)) {
            throw new UnknownFixtureException(fixture, RepairSickCall.FIXTURES);
        }
        String sagaId = UUID.randomUUID().toString();
        store.create(sagaId, PUBLISH_REPAIR, fixture, clock.instant());
        // shortcut: a saga running when the JVM stops stays RUNNING; add resume-on-startup when needed
        executor.execute(() -> publishRepair.run(sagaId, fixture));
        return sagaId;
    }

    public Optional<SagaView> find(String sagaId) {
        return store.find(sagaId);
    }
}
