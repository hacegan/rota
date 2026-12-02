package dev.rota.bootstrap;

import com.mongodb.client.MongoClient;
import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.saga.PublishRepairSaga;
import dev.rota.saga.PublishRepairSteps;
import dev.rota.saga.RepairSagaSteps;
import dev.rota.saga.SagaStore;
import dev.rota.saga.SagaView;
import dev.rota.saga.Sagas;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static com.mongodb.client.model.Filters.eq;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P15 publish-repair saga, profiles postgres,events,saga: real PostgreSQL + Kafka + MongoDB
 * (Testcontainers). Tests 3-5 (circuit breaker, bulkhead, retry) are unit tests in the saga module
 * (SagaResilienceTest).
 *
 * <ol>
 *   <li>happy path: POST -> saga COMPLETED, five steps persisted, dossier PUBLISHED, RosterRepaired on Kafka;</li>
 *   <li>forced failure at EMIT_ROSTER_REPAIRED: completed steps compensated (pins released, dossier
 *       COMPENSATED), nothing deleted.</li>
 * </ol>
 */
@SpringBootTest
@ActiveProfiles({"postgres", "events", "saga"})
class SagaApiTest {

    /** Must match VERSIONS.md (checked by verify_p15). */
    static final String POSTGRES_IMAGE = "postgres:19.0";
    static final String KAFKA_IMAGE = "apache/kafka:4.4.0";
    static final String MONGO_IMAGE = "mongo:9.0.8";
    static final String TOPIC = "rota.Roster.events";
    static final String MONGO_DATABASE = "rota_saga_test";

    @SuppressWarnings("resource") // stopped by Testcontainers' Ryuk when the test JVM ends
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse(POSTGRES_IMAGE))
            .withEnv("POSTGRES_DB", "rota_saga_test")
            .withEnv("POSTGRES_USER", "rota")
            .withEnv("POSTGRES_PASSWORD", "rota-test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    @SuppressWarnings("resource")
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse(KAFKA_IMAGE));

    @SuppressWarnings("resource")
    static final GenericContainer<?> MONGO = new GenericContainer<>(DockerImageName.parse(MONGO_IMAGE))
            .withExposedPorts(27017)
            .waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(3)));

    static {
        POSTGRES.start();
        KAFKA.start();
        MONGO.start();
        Properties admin = new Properties();
        admin.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        try (Admin client = Admin.create(admin)) {
            client.createTopics(List.of(new NewTopic(TOPIC, 1, (short) 1))).all().get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("could not create topic " + TOPIC, e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("rota.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/rota_saga_test");
        registry.add("rota.datasource.username", () -> "rota");
        registry.add("rota.datasource.password", () -> "rota-test-only");
        registry.add("rota.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("rota.events.topic", () -> TOPIC);
        registry.add("rota.saga.mongo-uri", () -> "mongodb://" + MONGO.getHost() + ":" + MONGO.getMappedPort(27017));
        registry.add("rota.saga.mongo-database", () -> MONGO_DATABASE);
        registry.add("rota.saga.retry.wait", () -> "PT0.1S");
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private SagaStore sagaStore;

    @Autowired
    private RepairSagaSteps repairSagaSteps;

    @Autowired
    private MongoClient mongo;

    @Autowired
    private DataSource dataSource;

    private MockMvc mockMvc;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc = new JdbcTemplate(dataSource);
    }

    // --- test 1 ---------------------------------------------------------------------------------

    @Test
    void happyPathSagaCompletes() throws Exception {
        MvcResult accepted = mockMvc.perform(post("/api/sagas/publish-repair").param("fixture", "sick"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", startsWith("/api/sagas/")))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andReturn();
        String location = accepted.getResponse().getHeader("Location");
        assertNotNull(location);
        String sagaId = location.substring(location.lastIndexOf('/') + 1);

        SagaView saga = awaitStatus(sagaId, PublishRepairSaga.COMPLETED);
        assertEquals(List.of("LOAD_DOSSIER", "VALIDATE_REPAIR", "PERSIST_READ_MODEL", "EMIT_ROSTER_REPAIRED",
                "MARK_PUBLISHED"), saga.steps().stream().map(SagaView.Step::step).toList());
        saga.steps().forEach(step -> assertEquals("COMPLETED", step.status(), step.step()));
        assertNotNull(saga.rosterId());
        assertNull(saga.pinsReleasedAt(), "pins stay held by the published roster");
        assertEquals(5, jdbc.queryForObject("select count(*) from saga_step where saga_id = ?", Integer.class, sagaId));
        assertEquals("PUBLISHED", dossier(sagaId).getString("status"));
        assertTrue(rosterRepairedOnKafka(saga.rosterId()), "RosterRepaired for " + saga.rosterId() + " on " + TOPIC);

        mockMvc.perform(get("/api/sagas/" + sagaId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sagaId").value(sagaId))
                .andExpect(jsonPath("$.sagaType").value(Sagas.PUBLISH_REPAIR))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.steps", hasSize(5)))
                .andExpect(jsonPath("$.steps[0].step").value("LOAD_DOSSIER"))
                .andExpect(jsonPath("$.steps[4].step").value("MARK_PUBLISHED"))
                .andExpect(jsonPath("$.steps[4].finishedAt").isNotEmpty());

        mockMvc.perform(get("/api/sagas/" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("saga_not_found"));
        mockMvc.perform(post("/api/sagas/publish-repair").param("fixture", "mini"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unknown_fixture"));
    }

    // --- test 2 ---------------------------------------------------------------------------------

    @Test
    void failureAtEmitTriggersCompensation() throws Exception {
        PublishRepairSteps failingEmit = new PublishRepairSteps() {
            @Override
            public RepairInput loadDossier(String fixture) {
                return repairSagaSteps.loadDossier(fixture);
            }

            @Override
            public RosterPlan validateRepair(RepairInput input) {
                return repairSagaSteps.validateRepair(input);
            }

            @Override
            public Roster persistReadModel(String sagaId, RepairInput input, RosterPlan plan) {
                return repairSagaSteps.persistReadModel(sagaId, input, plan);
            }

            @Override
            public String emitRosterRepaired(Roster roster) {
                throw new IllegalStateException("forced EMIT failure (test)");
            }

            @Override
            public void markPublished(String sagaId, Roster roster) {
                repairSagaSteps.markPublished(sagaId, roster);
            }

            @Override
            public void compensateReadModel(String sagaId) {
                repairSagaSteps.compensateReadModel(sagaId);
            }
        };
        String sagaId = UUID.randomUUID().toString();
        sagaStore.create(sagaId, Sagas.PUBLISH_REPAIR, "sick", Instant.now());

        new PublishRepairSaga(sagaStore, failingEmit, Clock.systemUTC()).run(sagaId, "sick");

        SagaView saga = sagaStore.find(sagaId).orElseThrow();
        assertEquals(PublishRepairSaga.COMPENSATED, saga.status());
        assertTrue(saga.error().contains("EMIT_ROSTER_REPAIRED") && saga.error().contains("forced EMIT failure"),
                saga.error());
        assertEquals(List.of("LOAD_DOSSIER:COMPENSATED", "VALIDATE_REPAIR:COMPENSATED", "PERSIST_READ_MODEL:COMPENSATED",
                        "EMIT_ROSTER_REPAIRED:FAILED"),
                saga.steps().stream().map(step -> step.step() + ":" + step.status()).toList(),
                "MARK_PUBLISHED never started");
        saga.steps().stream().limit(3).forEach(step -> assertNotNull(step.compensatedAt(), step.step()));

        // pins released, dossier marked, roster kept: compensation marks state and never deletes
        assertTrue(saga.pinnedSeatIds().isEmpty());
        assertNotNull(saga.pinsReleasedAt());
        assertEquals("COMPENSATED", dossier(sagaId).getString("status"));
        assertEquals(1, jdbc.queryForObject("select count(*) from roster where id = ?", Integer.class, saga.rosterId()));

        mockMvc.perform(get("/api/sagas/" + sagaId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPENSATED"))
                .andExpect(jsonPath("$.steps[3].status").value("FAILED"))
                .andExpect(jsonPath("$.steps[1].compensation", startsWith("pins released")));
    }

    // --- helpers --------------------------------------------------------------------------------

    private SagaView awaitStatus(String sagaId, String expected) throws InterruptedException {
        SagaView[] saga = new SagaView[1];
        await(() -> {
            saga[0] = sagaStore.find(sagaId).orElse(null);
            return saga[0] != null && expected.equals(saga[0].status());
        }, Duration.ofSeconds(120), "saga " + sagaId + " " + expected);
        return saga[0];
    }

    private Document dossier(String sagaId) {
        Document dossier = mongo.getDatabase(MONGO_DATABASE).getCollection(RepairSagaSteps.DOSSIERS)
                .find(eq("_id", sagaId)).first();
        assertNotNull(dossier, "dossier " + sagaId);
        return dossier;
    }

    private static boolean rosterRepairedOnKafka(String rosterId) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "rota-saga-test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(TOPIC));
            while (System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (rosterId.equals(record.key()) && record.value().contains("\"eventType\":\"RosterRepaired\"")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static void await(BooleanSupplier condition, Duration timeout, String what) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(250);
        }
        throw new AssertionError("timed out waiting for: " + what);
    }
}
