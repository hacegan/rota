package dev.rota.bootstrap;

import dev.rota.application.RosterNotFoundException;
import dev.rota.application.StorageUnavailableException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** P27: the roster-store breaker counts database failures only, translates them, and stops calling when open. */
class StorageCircuitBreakerTest {

    @Test
    void databaseFailuresOpenTheBreakerAndOpenMeansNoCall() {
        StorageCircuitBreaker breaker = new StorageCircuitBreaker(4, 50, Duration.ofMinutes(1));
        AtomicInteger calls = new AtomicInteger();

        for (int i = 0; i < 4; i++) {
            assertThrows(StorageUnavailableException.class, () -> breaker.call(() -> {
                calls.incrementAndGet();
                throw new DataAccessResourceFailureException("connection refused");
            }));
        }
        assertEquals(CircuitBreaker.State.OPEN, breaker.state());
        assertThrows(StorageUnavailableException.class, () -> breaker.call(() -> calls.incrementAndGet()));
        assertEquals(4, calls.get(), "no call while open, and no retry before");
    }

    @Test
    void domainOutcomesAreNotStorageFailures() {
        StorageCircuitBreaker breaker = new StorageCircuitBreaker(4, 50, Duration.ofMinutes(1));
        for (int i = 0; i < 8; i++) {
            assertThrows(RosterNotFoundException.class, () -> breaker.call(() -> {
                throw new RosterNotFoundException("r404");
            }));
        }
        assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
    }
}
