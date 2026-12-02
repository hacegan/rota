package dev.rota.saga;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import dev.rota.application.FixturePort;
import dev.rota.application.RosterRepository;
import dev.rota.application.SchedulingPort;
import dev.rota.messaging.EventSender;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Publish-repair saga (P15), only under Spring profile {@code saga}, which also needs {@code postgres}
 * (saga tables, roster store) and {@code events} (the Kafka EventSender). Wired by hand like P10-P14;
 * Resilience4j is configured here, programmatically, from {@code rota.saga.*} properties
 * (application-saga.properties).
 *
 * <p>Properties (defaults in brackets):
 * <ul>
 *   <li>{@code rota.saga.mongo-uri} [mongodb://localhost:27017], {@code rota.saga.mongo-database} [rota]</li>
 *   <li>{@code rota.saga.executor-threads} [2]: sagas running at once</li>
 *   <li>{@code rota.saga.solver.max-concurrent} [1], {@code rota.saga.solver.max-wait} [PT0S]: solver bulkhead</li>
 *   <li>{@code rota.saga.retry.max-attempts} [3], {@code rota.saga.retry.wait} [PT0.5S]</li>
 *   <li>{@code rota.saga.breaker.window} [10], {@code rota.saga.breaker.failure-rate} [50],
 *       {@code rota.saga.breaker.open-wait} [PT30S]</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Profile("saga")
public class SagaConfiguration {

    @Bean(destroyMethod = "close")
    MongoClient sagaMongoClient(@Value("${rota.saga.mongo-uri:mongodb://localhost:27017}") String uri) {
        return MongoClients.create(uri);
    }

    @Bean
    SagaResilience sagaResilience(@Value("${rota.saga.solver.max-concurrent:1}") int solverMaxConcurrent,
                                  @Value("${rota.saga.solver.max-wait:PT0S}") String solverMaxWait,
                                  @Value("${rota.saga.retry.max-attempts:3}") int retryMaxAttempts,
                                  @Value("${rota.saga.retry.wait:PT0.5S}") String retryWait,
                                  @Value("${rota.saga.breaker.window:10}") int breakerWindow,
                                  @Value("${rota.saga.breaker.failure-rate:50}") float breakerFailureRate,
                                  @Value("${rota.saga.breaker.open-wait:PT30S}") String breakerOpenWait) {
        return new SagaResilience(new SagaResilience.Settings(solverMaxConcurrent, Duration.parse(solverMaxWait),
                retryMaxAttempts, Duration.parse(retryWait), breakerWindow, breakerFailureRate,
                Duration.parse(breakerOpenWait)));
    }

    @Bean
    SagaStore sagaStore(DataSource dataSource) {
        return new SagaStore(dataSource);
    }

    @Bean
    RepairSagaSteps repairSagaSteps(FixturePort fixtures, SchedulingPort scheduling, RosterRepository rosters,
                                    EventSender kafkaEventSender, MongoClient sagaMongoClient,
                                    @Value("${rota.saga.mongo-database:rota}") String database,
                                    SagaResilience sagaResilience, Clock clock) {
        return new RepairSagaSteps(fixtures, scheduling, rosters, kafkaEventSender,
                sagaMongoClient.getDatabase(database).getCollection(RepairSagaSteps.DOSSIERS), sagaResilience, clock);
    }

    @Bean
    PublishRepairSaga publishRepairSaga(SagaStore sagaStore, RepairSagaSteps repairSagaSteps, Clock clock) {
        return new PublishRepairSaga(sagaStore, repairSagaSteps, clock);
    }

    /** Runs sagas off the request thread; interrupted on shutdown (a running saga stays RUNNING). */
    @Bean(destroyMethod = "shutdownNow")
    ExecutorService sagaExecutor(@Value("${rota.saga.executor-threads:2}") int threads) {
        return Executors.newFixedThreadPool(threads);
    }

    @Bean
    Sagas sagas(SagaStore sagaStore, PublishRepairSaga publishRepairSaga, ExecutorService sagaExecutor, Clock clock) {
        return new Sagas(sagaStore, publishRepairSaga, sagaExecutor, clock);
    }
}
