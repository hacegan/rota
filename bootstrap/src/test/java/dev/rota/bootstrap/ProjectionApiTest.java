package dev.rota.bootstrap;

import dev.rota.projection.ReadRosterCache;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P12 CQRS read side, profiles postgres,projection, real PostgreSQL + Kafka + Redis (Testcontainers).
 * Events are produced straight to the routed topic in the outbox format (persistence EventPayloads,
 * headers eventId / eventType / aggregateType), so duplicates and ordering are under test control.
 *
 * <ol>
 *   <li>event -> read model updated (GET /api/read/rosters/{id});</li>
 *   <li>duplicate event -> processed once (processed_event + events_applied);</li>
 *   <li>second read is a cache hit (served from Redis even after the row changed underneath);</li>
 *   <li>RosterRepaired evicts the cache entry, the next read shows the repair.</li>
 * </ol>
 */
@SpringBootTest
@ActiveProfiles({"postgres", "projection"})
class ProjectionApiTest {

    /** Must match VERSIONS.md and platform/compose/*.yml (checked by verify_p12). */
    static final String POSTGRES_IMAGE = "postgres:19.0";
    static final String KAFKA_IMAGE = "apache/kafka:4.4.0";
    static final String REDIS_IMAGE = "redis:8.12.0";
    /** A routed topic (P11 EventRouter / P10 poller default). */
    static final String TOPIC = "rota.Roster.events";

    @SuppressWarnings("resource") // stopped by Testcontainers' Ryuk when the test JVM ends
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse(POSTGRES_IMAGE))
            .withEnv("POSTGRES_DB", "rota_projection_test")
            .withEnv("POSTGRES_USER", "rota")
            .withEnv("POSTGRES_PASSWORD", "rota-test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    @SuppressWarnings("resource")
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse(KAFKA_IMAGE));

    @SuppressWarnings("resource")
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse(REDIS_IMAGE))
            .withExposedPorts(6379)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\s", 1));

    static final KafkaProducer<String, String> PRODUCER;

    static {
        POSTGRES.start();
        KAFKA.start();
        REDIS.start();
        Properties admin = new Properties();
        admin.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        try (Admin client = Admin.create(admin)) {
            // one partition: the test relies on send order = consume order
            client.createTopics(List.of(new NewTopic(TOPIC, 1, (short) 1))).all().get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("could not create topic " + TOPIC, e);
        }
        Properties producer = new Properties();
        producer.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        producer.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        producer.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        producer.put(ProducerConfig.ACKS_CONFIG, "all");
        PRODUCER = new KafkaProducer<>(producer);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("rota.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/rota_projection_test");
        registry.add("rota.datasource.username", () -> "rota");
        registry.add("rota.datasource.password", () -> "rota-test-only");
        registry.add("rota.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("rota.redis.host", REDIS::getHost);
        registry.add("rota.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("rota.projection.group-id", () -> "rota-projection-test-" + UUID.randomUUID());
    }

    @AfterAll
    static void closeProducer() {
        PRODUCER.close(Duration.ofSeconds(5));
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private StringRedisTemplate redis;

    private MockMvc mockMvc;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc = new JdbcTemplate(dataSource);
    }

    // --- test 1 ---------------------------------------------------------------------------------

    @Test
    void eventUpdatesReadModel() throws Exception {
        String rosterId = "r-" + UUID.randomUUID();
        mockMvc.perform(get("/api/read/rosters/" + rosterId)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("roster_not_found"));

        String eventId = send(solved(rosterId, Instant.parse("2026-12-01T08:00:00Z"), -5));
        awaitProcessed(eventId);

        mockMvc.perform(get("/api/read/rosters/" + rosterId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosterId").value(rosterId))
                .andExpect(jsonPath("$.fixture").value("mini"))
                .andExpect(jsonPath("$.lastEventType").value("RosterSolved"))
                .andExpect(jsonPath("$.score.soft").value(-5))
                .andExpect(jsonPath("$.score.feasible").value(true))
                .andExpect(jsonPath("$.assignedSeats").value(10))
                .andExpect(jsonPath("$.unassignedSeats").value(0))
                .andExpect(jsonPath("$.lastEventId").value(eventId))
                .andExpect(jsonPath("$.eventsApplied").value(1));
    }

    // --- test 2 ---------------------------------------------------------------------------------

    @Test
    void duplicateEventIsProcessedOnce() throws Exception {
        String rosterId = "r-" + UUID.randomUUID();
        Event event = solved(rosterId, Instant.parse("2026-12-01T08:00:00Z"), -5);
        send(event);
        send(event); // same eventId: at-least-once redelivery
        // single partition: once the marker is processed, both copies were consumed before it
        String marker = send(solved("r-marker-" + UUID.randomUUID(), Instant.now(), 0));
        awaitProcessed(marker);

        assertEquals(1, jdbc.queryForObject("select count(*) from processed_event where event_id = ?::uuid",
                Integer.class, event.id()));
        assertEquals(1, jdbc.queryForObject("select events_applied from read_roster where roster_id = ?",
                Integer.class, rosterId), "duplicate must not be applied twice");
    }

    // --- test 3 ---------------------------------------------------------------------------------

    @Test
    void secondReadIsCacheHit() throws Exception {
        String rosterId = "r-" + UUID.randomUUID();
        awaitProcessed(send(solved(rosterId, Instant.parse("2026-12-01T08:00:00Z"), -5)));
        String key = ReadRosterCache.key(rosterId);
        assertEquals(Boolean.FALSE, redis.hasKey(key), "nothing cached before the first read");

        mockMvc.perform(get("/api/read/rosters/" + rosterId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.fixture").value("mini"));
        assertEquals(Boolean.TRUE, redis.hasKey(key), "first read fills the cache");
        Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        assertTrue(ttl != null && ttl > 0, "cache entry has a TTL, was " + ttl);

        // change the row behind the cache: a cache hit still returns the cached JSON
        jdbc.update("update read_roster set fixture = 'changed-behind-cache' where roster_id = ?", rosterId);
        mockMvc.perform(get("/api/read/rosters/" + rosterId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.fixture").value("mini"));
    }

    // --- test 4 ---------------------------------------------------------------------------------

    @Test
    void repairEventEvictsCache() throws Exception {
        String rosterId = "r-" + UUID.randomUUID();
        awaitProcessed(send(solved(rosterId, Instant.parse("2026-12-01T08:00:00Z"), -5)));
        mockMvc.perform(get("/api/read/rosters/" + rosterId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.lastEventType").value("RosterSolved"));
        String key = ReadRosterCache.key(rosterId);
        assertEquals(Boolean.TRUE, redis.hasKey(key));

        awaitProcessed(send(repaired(rosterId, Instant.parse("2026-12-01T09:00:00Z"))));
        await(() -> Boolean.FALSE.equals(redis.hasKey(key)), Duration.ofSeconds(10), "cache entry evicted");

        mockMvc.perform(get("/api/read/rosters/" + rosterId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastEventType").value("RosterRepaired"))
                .andExpect(jsonPath("$.changedSeatIds[0]").value("S06#0"))
                .andExpect(jsonPath("$.assignedSeats").value(10)) // kept from RosterSolved
                .andExpect(jsonPath("$.eventsApplied").value(2));
    }

    // --- helpers --------------------------------------------------------------------------------

    record Event(String id, String type, String rosterId, String json) {
    }

    /** Same envelope + fields as persistence EventPayloads (P10). */
    private static Event solved(String rosterId, Instant occurredAt, long soft) {
        String id = UUID.randomUUID().toString();
        return new Event(id, "RosterSolved", rosterId, "{\"eventId\":\"" + id + "\",\"eventType\":\"RosterSolved\","
                + "\"aggregateType\":\"Roster\",\"aggregateId\":\"" + rosterId + "\",\"occurredAt\":\"" + occurredAt + "\","
                + "\"rosterId\":\"" + rosterId + "\",\"fixture\":\"mini\",\"hardScore\":0,\"mediumScore\":0,"
                + "\"softScore\":" + soft + ",\"assignedSeats\":10,\"unassignedSeats\":0}");
    }

    private static Event repaired(String rosterId, Instant occurredAt) {
        String id = UUID.randomUUID().toString();
        return new Event(id, "RosterRepaired", rosterId, "{\"eventId\":\"" + id + "\",\"eventType\":\"RosterRepaired\","
                + "\"aggregateType\":\"Roster\",\"aggregateId\":\"" + rosterId + "\",\"occurredAt\":\"" + occurredAt + "\","
                + "\"rosterId\":\"" + rosterId + "\",\"fixture\":\"mini\",\"hardScore\":0,\"mediumScore\":0,"
                + "\"softScore\":-7,\"unassignedSeats\":1,\"changedSeatIds\":[\"S06#0\"]}");
    }

    private static String send(Event event) throws Exception {
        ProducerRecord<String, String> record = new ProducerRecord<>(TOPIC, event.rosterId(), event.json());
        record.headers().add("eventId", event.id().getBytes(StandardCharsets.UTF_8));
        record.headers().add("eventType", event.type().getBytes(StandardCharsets.UTF_8));
        record.headers().add("aggregateType", "Roster".getBytes(StandardCharsets.UTF_8));
        PRODUCER.send(record).get(30, TimeUnit.SECONDS);
        return event.id();
    }

    private void awaitProcessed(String eventId) throws InterruptedException {
        await(() -> jdbc.queryForObject("select count(*) from processed_event where event_id = ?::uuid",
                Integer.class, eventId) == 1, Duration.ofSeconds(60), "event " + eventId + " processed");
    }

    private static void await(BooleanSupplier condition, Duration timeout, String what) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("timed out waiting for: " + what);
    }
}
