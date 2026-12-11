package dev.rota.application;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Where CPU-bound solver work runs (P27). Solving is pure CPU, so it gets a FIXED pool of PLATFORM threads
 * (never virtual threads: they would only multiply CPU contention) and a BOUNDED queue. When both are full a
 * call fails at once with {@link SolverBusyException} instead of piling up threads or memory. The caller
 * waits at most {@code maxWait} for its result. The request context is re-bound on the solver thread.
 * <p>
 * {@link #direct()} (the default outside profile resilience) runs on the caller's thread, unchanged
 * behaviour. The admission bulkhead of the saga (SagaResilience, semaphore) stays in front of this pool and
 * is reused, not duplicated.
 */
public final class SolverPool implements AutoCloseable {

    private final ThreadPoolExecutor executor;
    private final Duration maxWait;

    private SolverPool(ThreadPoolExecutor executor, Duration maxWait) {
        this.executor = executor;
        this.maxWait = maxWait;
    }

    public static SolverPool direct() {
        return new SolverPool(null, Duration.ZERO);
    }

    public static SolverPool bounded(int threads, int queueCapacity, Duration maxWait) {
        if (threads < 1 || queueCapacity < 0) {
            throw new IllegalArgumentException("threads must be >= 1 and queueCapacity >= 0");
        }
        Objects.requireNonNull(maxWait, "maxWait");
        ThreadPoolExecutor executor = new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS,
                queueCapacity == 0 ? new java.util.concurrent.SynchronousQueue<>() : new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name("rota-solver-", 1).daemon(true).factory(),
                new ThreadPoolExecutor.AbortPolicy());
        return new SolverPool(executor, maxWait);
    }

    public <T> T run(Supplier<T> work) {
        Objects.requireNonNull(work, "work");
        if (executor == null) {
            return work.get();
        }
        RequestContext context = RequestContext.current().orElse(null);
        Future<T> future;
        try {
            future = executor.submit(() -> RequestContext.callWith(context, work));
        } catch (RejectedExecutionException e) {
            throw new SolverBusyException("solver pool full (" + executor.getMaximumPoolSize() + " threads, queue "
                    + (executor.getQueue().size() + executor.getQueue().remainingCapacity()) + "); try again later");
        }
        try {
            return future.get(maxWait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new SolverBusyException("solver result not ready within " + maxWait);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new SolverBusyException("interrupted while waiting for the solver");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(cause);
        }
    }

    /** Threads the pool may ever create (fixed). 0 for direct. */
    public int maxThreads() {
        return executor == null ? 0 : executor.getMaximumPoolSize();
    }

    /** Most threads the pool has had at once. */
    public int largestPoolSize() {
        return executor == null ? 0 : executor.getLargestPoolSize();
    }

    @Override
    public void close() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }
}
