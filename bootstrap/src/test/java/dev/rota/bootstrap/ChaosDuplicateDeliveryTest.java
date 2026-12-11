package dev.rota.bootstrap;

import dev.rota.projection.ReadRosterStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * P27 chaos drill 3: a duplicate-delivery storm. The same event (one event id) arrives 64 times at once,
 * half with Kafka headers and half without (payload fallback), the way redelivery after a broker or
 * consumer crash looks. The idempotent consumer (ReadRosterStore, P12) applies it exactly once.
 */
@SpringBootTest
@ActiveProfiles("postgres")
class ChaosDuplicateDeliveryTest {

    @SuppressWarnings("resource")
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse(PostgresProfileApiTest.POSTGRES_IMAGE))
            .withEnv("POSTGRES_DB", "rota_chaos_dup")
            .withEnv("POSTGRES_USER", "rota")
            .withEnv("POSTGRES_PASSWORD", "rota-test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("rota.datasource.url",
                () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/rota_chaos_dup");
        registry.add("rota.datasource.username", () -> "rota");
        registry.add("rota.datasource.password", () -> "rota-test-only");
    }

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager rotaTransactionManager;

    @Test
    void stormOfTheSameEventHasExactlyOneEffect() throws Exception {
        ReadRosterStore store = new ReadRosterStore(dataSource, rotaTransactionManager);
        String eventId = UUID.randomUUID().toString();
        String rosterId = "r-chaos-" + eventId.substring(0, 8);
        String payload = "{\"eventId\":\"" + eventId + "\",\"eventType\":\"RosterSolved\",\"aggregateType\":\"Roster\","
                + "\"aggregateId\":\"" + rosterId + "\",\"occurredAt\":\"2026-12-11T10:00:00Z\",\"rosterId\":\"" + rosterId + "\","
                + "\"fixture\":\"mini\",\"hardScore\":0,\"mediumScore\":0,\"softScore\":-10,\"assignedSeats\":8,\"unassignedSeats\":0}";

        int deliveries = 64;
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> applied = new ArrayList<>();
        try (ExecutorService consumers = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < deliveries; i++) {
                boolean withHeaders = i % 2 == 0;
                applied.add(consumers.submit(() -> {
                    go.await(10, TimeUnit.SECONDS);
                    return store.apply(withHeaders ? eventId : null, withHeaders ? "RosterSolved" : null, payload).isPresent();
                }));
            }
            go.countDown();
            int effects = 0;
            for (Future<Boolean> f : applied) {
                effects += f.get(60, TimeUnit.SECONDS) ? 1 : 0;
            }
            assertEquals(1, effects, "exactly one delivery has an effect");
        }

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertEquals(1, jdbc.queryForObject("select count(*) from processed_event where event_id = cast(? as uuid)", Integer.class, eventId));
        assertEquals(1, jdbc.queryForObject("select events_applied from read_roster where roster_id = ?", Integer.class, rosterId),
                "the read model saw the event once");
    }
}
