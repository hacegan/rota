package dev.rota.bootstrap;

import dev.rota.application.SolverPool;
import dev.rota.persistence.PostgresRosterRepository;
import dev.rota.persistence.TransactionalUnitOfWork;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

import java.time.Duration;

/**
 * P27, Spring profile {@code resilience} (application-resilience.properties). Default profile unchanged.
 * <ul>
 *   <li>{@link SolverPool}: fixed platform-thread pool + bounded queue for CPU-bound solver work
 *       ({@code rota.solver.pool.threads}, {@code .queue}, {@code .max-wait}); overflow -> 503 solver_busy.</li>
 *   <li>{@link RequestContextFilter}: ScopedValue request context, X-Correlation-Id in and out.</li>
 *   <li>with profile {@code postgres}: {@link StorageCircuitBreaker} in front of the roster store
 *       ({@code rota.resilience.storage.window}, {@code .failure-rate}, {@code .open-wait}); open -> 503
 *       storage_unavailable. Primary over the plain PostgreSQL beans, which stay unchanged underneath.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Profile("resilience")
public class ResilienceConfiguration {

    @Bean(destroyMethod = "close")
    SolverPool solverPool(@Value("${rota.solver.pool.threads:0}") int threads,
                          @Value("${rota.solver.pool.queue:8}") int queue,
                          @Value("${rota.solver.pool.max-wait:PT60S}") String maxWait) {
        int size = threads > 0 ? threads : Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
        return SolverPool.bounded(size, queue, Duration.parse(maxWait));
    }

    @Bean
    RequestContextFilter correlationIdFilter() { // not "requestContextFilter": Boot's WebMvcAutoConfiguration owns that bean name
        return new RequestContextFilter();
    }

    @Bean
    @Profile("postgres")
    StorageCircuitBreaker storageCircuitBreaker(@Value("${rota.resilience.storage.window:6}") int window,
                                                @Value("${rota.resilience.storage.failure-rate:50}") float failureRate,
                                                @Value("${rota.resilience.storage.open-wait:PT30S}") String openWait) {
        return new StorageCircuitBreaker(window, failureRate, Duration.parse(openWait));
    }

    @Bean
    @Primary
    @Profile("postgres")
    CircuitBreakingRosterRepository circuitBreakingRosterRepository(PostgresRosterRepository postgresRosterRepository,
                                                                    StorageCircuitBreaker storageCircuitBreaker) {
        return new CircuitBreakingRosterRepository(postgresRosterRepository, storageCircuitBreaker);
    }

    @Bean
    @Primary
    @Profile("postgres")
    CircuitBreakingUnitOfWork circuitBreakingUnitOfWork(TransactionalUnitOfWork transactionalUnitOfWork,
                                                        StorageCircuitBreaker storageCircuitBreaker) {
        return new CircuitBreakingUnitOfWork(transactionalUnitOfWork, storageCircuitBreaker);
    }
}
