package dev.rota.jobs;

import dev.rota.application.RepairSickCall;
import dev.rota.application.Roster;
import dev.rota.application.SolveRoster;
import org.bson.Document;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Consumer logic for one delivered job id.
 *
 * <ul>
 *   <li>Idempotent: {@link JobStore#claim} only takes a QUEUED job, so a duplicate delivery of a
 *       running or finished job is acknowledged and does nothing (counted in {@link #duplicatesSkipped}).</li>
 *   <li>Retry: a failed attempt puts the job back to QUEUED and throws, the listener container rejects
 *       with requeue, and the message is delivered again.</li>
 *   <li>DLQ: the attempt that reaches {@code maxAttempts} marks the job FAILED and throws
 *       {@link AmqpRejectAndDontRequeueException}, so RabbitMQ dead-letters the message to rota.jobs.dlq.</li>
 * </ul>
 */
public final class JobProcessor {

    private final JobStore store;
    private final SolveRoster solveRoster;
    private final RepairSickCall repairSickCall;
    private final Clock clock;
    private final int maxAttempts;
    private final AtomicLong duplicatesSkipped = new AtomicLong();

    public JobProcessor(JobStore store, SolveRoster solveRoster, RepairSickCall repairSickCall, Clock clock,
                        int maxAttempts) {
        this.store = Objects.requireNonNull(store, "store");
        this.solveRoster = Objects.requireNonNull(solveRoster, "solveRoster");
        this.repairSickCall = Objects.requireNonNull(repairSickCall, "repairSickCall");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1: " + maxAttempts);
        }
        this.maxAttempts = maxAttempts;
    }

    // shortcut: no retry delay (immediate requeue) and a job left RUNNING by a crash is never reclaimed; add a TTL retry queue / lease when needed
    public void process(String jobId) {
        Document job = store.claim(jobId, clock.instant(), maxAttempts);
        if (job == null) {
            duplicatesSkipped.incrementAndGet();
            return;
        }
        int attempt = job.getInteger("attempts");
        try {
            Roster roster = switch (Roster.Operation.valueOf(job.getString("operation"))) {
                case SOLVE -> solveRoster.solve(job.getString("fixture"));
                case REPAIR -> repairSickCall.repair(job.getString("fixture"));
            };
            store.succeed(jobId, roster, clock.instant());
        } catch (RuntimeException e) {
            String error = describe(e);
            if (attempt >= maxAttempts) {
                store.fail(jobId, error, clock.instant());
                throw new AmqpRejectAndDontRequeueException("job " + jobId + " failed after " + attempt + " attempts", e);
            }
            store.release(jobId, error);
            throw new IllegalStateException("job " + jobId + " attempt " + attempt + " failed; requeued", e);
        }
    }

    /** Deliveries acknowledged without work (duplicate, already running/finished, or unknown job id). */
    public long duplicatesSkipped() {
        return duplicatesSkipped.get();
    }

    private static String describe(RuntimeException e) {
        String text = e.getClass().getSimpleName() + ": " + e.getMessage();
        return text.length() > 500 ? text.substring(0, 500) : text;
    }
}
