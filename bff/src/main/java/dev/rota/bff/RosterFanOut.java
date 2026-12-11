package dev.rota.bff;

import dev.rota.application.GetRoster;
import dev.rota.application.RequestContext;
import dev.rota.application.Roster;
import dev.rota.application.RosterNotFoundException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * P27: I/O fan-out for the BFF query {@code rosters(ids)}: one VIRTUAL thread per roster read (each read is
 * a store round trip, so the work is waiting, not computing). Bounded on every axis:
 * <ul>
 *   <li>at most {@link #MAX_IDS} ids per call (more is a client error);</li>
 *   <li>one wall-clock budget for the whole fan-out; on timeout every unfinished read is cancelled;</li>
 *   <li>the executor is closed before returning, so no task outlives the call (no thread leak).</li>
 * </ul>
 * The request context (ScopedValue) is captured on the caller and re-bound in each task, because executor
 * threads do not inherit ScopedValue bindings. StructuredTaskScope would do this for us but is still preview
 * in JDK 27 (VERSIONS.md P27 d), so it is deliberately not used.
 */
public final class RosterFanOut {

    public static final int MAX_IDS = 25;

    private final GetRoster getRoster;
    private final Duration timeout;

    public RosterFanOut(GetRoster getRoster, Duration timeout) {
        this.getRoster = Objects.requireNonNull(getRoster, "getRoster");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
    }

    /** Rosters in the order of {@code ids}; null where an id has no roster. */
    public List<Roster> fetch(List<String> ids) {
        Objects.requireNonNull(ids, "ids");
        if (ids.size() > MAX_IDS) {
            throw new FanOutLimitException("at most " + MAX_IDS + " roster ids per request, got " + ids.size());
        }
        RequestContext context = RequestContext.current().orElse(null);
        List<Roster> result = new ArrayList<>(ids.size());
        try (ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Roster>> reads = new ArrayList<>(ids.size());
            for (String id : ids) {
                reads.add(readers.submit(() -> RequestContext.callWith(context, () -> find(id))));
            }
            long deadline = System.nanoTime() + timeout.toNanos();
            try {
                for (Future<Roster> read : reads) {
                    result.add(read.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS));
                }
            } catch (TimeoutException e) {
                reads.forEach(r -> r.cancel(true));
                throw new FanOutLimitException("roster reads did not finish within " + timeout);
            } catch (InterruptedException e) {
                reads.forEach(r -> r.cancel(true));
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while reading rosters", e);
            } catch (ExecutionException e) {
                reads.forEach(r -> r.cancel(true));
                if (e.getCause() instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new IllegalStateException(e.getCause());
            }
        }
        return result;
    }

    private Roster find(String id) {
        try {
            return getRoster.get(id);
        } catch (RosterNotFoundException e) {
            return null;
        }
    }

    /** Too many ids, or the fan-out ran out of time: a client-visible, bounded failure. */
    public static final class FanOutLimitException extends RuntimeException {

        public FanOutLimitException(String message) {
            super(message);
        }
    }
}
