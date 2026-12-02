package dev.rota.saga;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Resilience4j, programmatic core only (no Spring Boot starter):
 * <ul>
 *   <li>a semaphore bulkhead around solver execution: at most {@code solverMaxConcurrent} solver
 *       calls at once; an excess call waits up to {@code solverMaxWait}, then fails with
 *       {@code BulkheadFullException};</li>
 *   <li>retry around circuit breaker for the Kafka emit and for the MongoDB dossier writes, with one
 *       breaker and one retry per dependency. Each attempt counts in its breaker; an open breaker
 *       fails fast with {@link CallNotPermittedException}, which is not retried.</li>
 * </ul>
 */
public final class SagaResilience {

    public record Settings(int solverMaxConcurrent, Duration solverMaxWait, int retryMaxAttempts, Duration retryWait,
                           int breakerWindow, float breakerFailureRate, Duration breakerOpenWait) {

        public Settings {
            Objects.requireNonNull(solverMaxWait, "solverMaxWait");
            Objects.requireNonNull(retryWait, "retryWait");
            Objects.requireNonNull(breakerOpenWait, "breakerOpenWait");
        }
    }

    private final Bulkhead solver;
    private final CircuitBreaker kafkaEmitBreaker;
    private final Retry kafkaEmitRetry;
    private final CircuitBreaker dossierBreaker;
    private final Retry dossierRetry;

    public SagaResilience(Settings settings) {
        solver = Bulkhead.of("saga-solver", BulkheadConfig.custom()
                .maxConcurrentCalls(settings.solverMaxConcurrent())
                .maxWaitDuration(settings.solverMaxWait())
                .build());
        CircuitBreakerConfig breaker = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(settings.breakerWindow())
                .minimumNumberOfCalls(settings.breakerWindow())
                .failureRateThreshold(settings.breakerFailureRate())
                .waitDurationInOpenState(settings.breakerOpenWait())
                .build();
        RetryConfig retry = RetryConfig.custom()
                .maxAttempts(settings.retryMaxAttempts())
                .waitDuration(settings.retryWait())
                .ignoreExceptions(CallNotPermittedException.class)
                .build();
        kafkaEmitBreaker = CircuitBreaker.of("saga-kafka-emit", breaker);
        kafkaEmitRetry = Retry.of("saga-kafka-emit", retry);
        dossierBreaker = CircuitBreaker.of("saga-mongo-dossier", breaker);
        dossierRetry = Retry.of("saga-mongo-dossier", retry);
    }

    /** Solver execution behind the bulkhead. */
    public <T> T solver(Supplier<T> call) {
        return Bulkhead.decorateSupplier(solver, call).get();
    }

    /** Kafka emit: retry(circuit breaker(call)). */
    public void kafkaEmit(Runnable call) {
        Retry.decorateRunnable(kafkaEmitRetry, CircuitBreaker.decorateRunnable(kafkaEmitBreaker, call)).run();
    }

    /** MongoDB dossier write: retry(circuit breaker(call)). Writes must be idempotent (they are retried). */
    public void dossierWrite(Runnable call) {
        Retry.decorateRunnable(dossierRetry, CircuitBreaker.decorateRunnable(dossierBreaker, call)).run();
    }

    public CircuitBreaker kafkaEmitBreaker() {
        return kafkaEmitBreaker;
    }

    public CircuitBreaker dossierBreaker() {
        return dossierBreaker;
    }
}
