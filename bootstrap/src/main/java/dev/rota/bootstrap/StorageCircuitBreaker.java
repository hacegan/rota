package dev.rota.bootstrap;

import dev.rota.application.StorageUnavailableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * P27 (profiles postgres,resilience): one Resilience4j circuit breaker in front of the roster store
 * (repository and unit of work share it). Database failures (Spring DataAccessException /
 * TransactionException, e.g. no connection) count; domain outcomes such as "roster not found" do not.
 * Every storage failure and every call while OPEN becomes {@link StorageUnavailableException}: a fixed,
 * clean 503 instead of a driver stack trace, and fast while open (no connection attempt, no wait).
 * No retry here: the only retrying layer on this path is none (retry amplification factor 1, chaos drill 4).
 */
public final class StorageCircuitBreaker {

    private final CircuitBreaker breaker;

    public StorageCircuitBreaker(int window, float failureRate, Duration openWait) {
        breaker = CircuitBreaker.of("roster-store", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(window)
                .minimumNumberOfCalls(window)
                .failureRateThreshold(failureRate)
                .waitDurationInOpenState(openWait)
                .recordException(StorageCircuitBreaker::isStorageFailure)
                .build());
    }

    public <T> T call(Supplier<T> work) {
        try {
            return breaker.executeSupplier(work);
        } catch (CallNotPermittedException e) {
            throw new StorageUnavailableException("roster store circuit breaker is open", e);
        } catch (StorageUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            if (isStorageFailure(e)) {
                throw new StorageUnavailableException("roster store call failed", e);
            }
            throw e;
        }
    }

    public CircuitBreaker.State state() {
        return breaker.getState();
    }

    static boolean isStorageFailure(Throwable t) {
        return t instanceof DataAccessException || t instanceof TransactionException || t instanceof StorageUnavailableException;
    }
}
