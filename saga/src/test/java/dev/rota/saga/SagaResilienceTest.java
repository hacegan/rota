package dev.rota.saga;

import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P15 tests 3-5: the Resilience4j guards of the saga, without Docker. */
class SagaResilienceTest {

    /** Solver bulkhead 1, no wait; 2 attempts per guarded call; breaker opens at 50% of 4 calls. */
    private static SagaResilience resilience() {
        return new SagaResilience(new SagaResilience.Settings(1, Duration.ZERO, 2, Duration.ofMillis(10),
                4, 50, Duration.ofMinutes(1)));
    }

    // --- test 3 ---------------------------------------------------------------------------------

    @Test
    void circuitBreakerOpensAfterRepeatedFailures() {
        SagaResilience resilience = resilience();
        AtomicInteger attempts = new AtomicInteger();
        Runnable kafkaDown = () -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("broker not reachable");
        };

        // 2 calls x 2 attempts = 4 failures = a full window at 100% failure rate
        assertThrows(IllegalStateException.class, () -> resilience.kafkaEmit(kafkaDown));
        assertThrows(IllegalStateException.class, () -> resilience.kafkaEmit(kafkaDown));
        assertEquals(4, attempts.get());
        assertEquals(CircuitBreaker.State.OPEN, resilience.kafkaEmitBreaker().getState());

        // open: fails fast, the call is not attempted and not retried
        assertThrows(CallNotPermittedException.class, () -> resilience.kafkaEmit(kafkaDown));
        assertEquals(4, attempts.get());
        // the MongoDB dossier has its own breaker
        assertEquals(CircuitBreaker.State.CLOSED, resilience.dossierBreaker().getState());
    }

    // --- test 4 ---------------------------------------------------------------------------------

    @Test
    void bulkheadRejectsExcessConcurrentSolverCalls() throws Exception {
        SagaResilience resilience = resilience();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> resilience.solver(() -> {
            entered.countDown();
            await(release);
            return "first";
        }));
        assertTrue(entered.await(10, TimeUnit.SECONDS), "first solver call started");

        AtomicInteger secondRan = new AtomicInteger();
        assertThrows(BulkheadFullException.class, () -> resilience.solver(() -> secondRan.incrementAndGet()));
        assertEquals(0, secondRan.get(), "rejected call never reached the solver");

        release.countDown();
        assertEquals("first", first.get(10, TimeUnit.SECONDS));
        assertEquals("again", resilience.solver(() -> "again"), "permit is free again");
    }

    // --- test 5 ---------------------------------------------------------------------------------

    @Test
    void retrySucceedsOnTransientFailure() {
        SagaResilience resilience = new SagaResilience(new SagaResilience.Settings(1, Duration.ZERO, 3,
                Duration.ofMillis(10), 10, 50, Duration.ofMinutes(1)));
        AtomicInteger attempts = new AtomicInteger();

        resilience.dossierWrite(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw new IllegalStateException("transient: primary stepping down");
            }
        });

        assertEquals(3, attempts.get(), "two failures, then success");
        assertEquals(CircuitBreaker.State.CLOSED, resilience.dossierBreaker().getState());
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
