package dev.rota.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P27: the bounded solver pool saturates cleanly, never grows past its size, and carries the request context. */
class SolverPoolTest {

    private final List<SolverPool> pools = new ArrayList<>();

    @AfterEach
    void close() {
        pools.forEach(SolverPool::close);
    }

    @Test
    void saturationRejectsAtOnceInsteadOfQueueingForever() throws Exception {
        SolverPool pool = pool(1, 1, Duration.ofSeconds(10));
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor();
        try {
            Future<String> first = callers.submit(() -> pool.run(() -> {
                running.countDown();
                await(release);
                return "first";
            }));
            assertTrue(running.await(5, TimeUnit.SECONDS));
            Future<String> queued = callers.submit(() -> pool.run(() -> "queued"));
            waitUntil(() -> pool.largestPoolSize() == 1 && queueOccupied(pool));

            long start = System.nanoTime();
            assertThrows(SolverBusyException.class, () -> pool.run(() -> "third"), "thread busy + queue full");
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(1), "rejection is immediate");

            release.countDown();
            assertEquals("first", first.get(5, TimeUnit.SECONDS));
            assertEquals("queued", queued.get(5, TimeUnit.SECONDS));
        } finally {
            callers.shutdownNow();
        }
    }

    @Test
    void waitBudgetTurnsASlowSolveIntoACleanBusyError() {
        SolverPool pool = pool(1, 0, Duration.ofMillis(200));
        assertThrows(SolverBusyException.class, () -> pool.run(() -> {
            await(new CountDownLatch(1));
            return "never";
        }));
    }

    @Test
    void manyCallsNeverCreateMoreThreadsThanThePoolSize() throws Exception {
        SolverPool pool = pool(2, 64, Duration.ofSeconds(30));
        int before = ManagementFactory.getThreadMXBean().getThreadCount();
        try (ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                int n = i;
                results.add(callers.submit(() -> {
                    try {
                        return pool.run(() -> cpu(n));
                    } catch (SolverBusyException e) {
                        return -1;
                    }
                }));
            }
            for (Future<Integer> result : results) {
                result.get(30, TimeUnit.SECONDS);
            }
        }
        assertTrue(pool.largestPoolSize() <= 2, "largest pool size " + pool.largestPoolSize());
        int after = ManagementFactory.getThreadMXBean().getThreadCount();
        assertTrue(after - before <= 2 + Runtime.getRuntime().availableProcessors(),
                "platform threads grew from " + before + " to " + after);
    }

    @Test
    void requestContextIsReboundOnTheSolverThread() {
        SolverPool pool = pool(1, 1, Duration.ofSeconds(5));
        AtomicReference<String> seen = new AtomicReference<>();
        AtomicReference<Boolean> platform = new AtomicReference<>();
        RequestContext.callWith(new RequestContext("corr-12345678"), () -> pool.run(() -> {
            seen.set(RequestContext.current().map(RequestContext::correlationId).orElse("unbound"));
            platform.set(!Thread.currentThread().isVirtual());
            return null;
        }));
        assertEquals("corr-12345678", seen.get());
        assertTrue(platform.get(), "solver work runs on a platform thread");
        assertFalse(RequestContext.current().isPresent(), "nothing leaks after the call");
    }

    @Test
    void directPoolRunsOnTheCallerAndFailuresPassThrough() {
        SolverPool direct = SolverPool.direct();
        assertEquals(Thread.currentThread().getName(), direct.run(() -> Thread.currentThread().getName()));
        assertEquals(0, direct.maxThreads());
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> pool(1, 1, Duration.ofSeconds(5)).run(() -> {
                    throw new IllegalStateException("solver bug");
                }));
        assertEquals("solver bug", e.getMessage());
    }

    @Test
    void correlationIdsAreValidated() {
        assertThrows(IllegalArgumentException.class, () -> new RequestContext("bad id with spaces"));
        assertEquals(null, RequestContext.validOrNull("x"));
        assertEquals("abcd-1234", RequestContext.validOrNull("abcd-1234"));
    }

    private SolverPool pool(int threads, int queue, Duration maxWait) {
        SolverPool pool = SolverPool.bounded(threads, queue, maxWait);
        pools.add(pool);
        return pool;
    }

    private static boolean queueOccupied(SolverPool pool) {
        try {
            var field = SolverPool.class.getDeclaredField("executor");
            field.setAccessible(true);
            return ((java.util.concurrent.ThreadPoolExecutor) field.get(pool)).getQueue().size() == 1;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int cpu(int n) {
        long x = n;
        for (int i = 0; i < 200_000; i++) {
            x = x * 31 + i;
        }
        return (int) (x & 0xff);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertTrue(condition.getAsBoolean(), "condition not reached");
    }
}
