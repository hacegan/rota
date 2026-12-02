package dev.rota.jobs;

import dev.rota.application.RepairSickCall;
import dev.rota.application.Roster;
import dev.rota.application.SolveRoster;
import dev.rota.application.UnknownFixtureException;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** What the jobs endpoints call: submit a job, read its dossier, read the dead-letter depth. */
public final class Jobs {

    private final JobStore store;
    private final JobQueue queue;
    private final Clock clock;

    public Jobs(JobStore store, JobQueue queue, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.queue = Objects.requireNonNull(queue, "queue");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Validates the fixture like the synchronous endpoints, stores the job as QUEUED, then enqueues it.
     * The dossier is written first, so the consumer always finds it.
     */
    public String submit(Roster.Operation operation, String fixture) {
        Set<String> allowed = operation == Roster.Operation.SOLVE ? SolveRoster.FIXTURES : RepairSickCall.FIXTURES;
        if (fixture == null || !allowed.contains(fixture)) {
            throw new UnknownFixtureException(fixture, allowed);
        }
        String jobId = UUID.randomUUID().toString();
        store.create(jobId, fixture, operation, clock.instant());
        try {
            queue.publish(jobId);
        } catch (RuntimeException e) {
            store.fail(jobId, "enqueue failed: " + e.getMessage(), clock.instant());
            throw e;
        }
        return jobId;
    }

    public Optional<String> dossierJson(String jobId) {
        return store.json(jobId);
    }

    public long deadLetterDepth() {
        return queue.deadLetterDepth();
    }
}
