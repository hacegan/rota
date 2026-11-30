package dev.rota.bootstrap;

import dev.rota.application.DomainEventPort;
import dev.rota.persistence.OutboxEventWriter;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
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
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Profiles "postgres,events" end to end: POST /api/rosters/solve stores the roster and an outbox
 * row; the scheduled relay publishes it to Kafka and marks it published. Real PostgreSQL and real
 * Kafka (Testcontainers). The topic is created by the broker on first use (apache/kafka default
 * auto.create.topics.enable=true).
 */
@SpringBootTest
@ActiveProfiles({"postgres", "events"})
class EventsProfileApiTest {

    /** Must match VERSIONS.md and platform/compose/*.yml (checked by verify_p10). */
    static final String POSTGRES_IMAGE = "postgres:19.0";
    static final String KAFKA_IMAGE = "apache/kafka:4.4.0";
    static final String TOPIC = "rota.roster-events.api-test";

    @SuppressWarnings("resource") // stopped by Testcontainers' Ryuk when the test JVM ends
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse(POSTGRES_IMAGE))
            .withEnv("POSTGRES_DB", "rota_events_test")
            .withEnv("POSTGRES_USER", "rota")
            .withEnv("POSTGRES_PASSWORD", "rota-test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    @SuppressWarnings("resource")
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse(KAFKA_IMAGE));

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("rota.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/rota_events_test");
        registry.add("rota.datasource.username", () -> "rota");
        registry.add("rota.datasource.password", () -> "rota-test-only");
        registry.add("rota.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("rota.events.topic", () -> TOPIC);
        registry.add("rota.outbox.poll-interval", () -> "PT0.2S");
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private DomainEventPort events;

    @Autowired
    private DataSource dataSource;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void eventPortIsTheOutboxWriter() {
        assertInstanceOf(OutboxEventWriter.class, events);
    }

    @Test
    void solveViaApiReachesKafkaThroughTheOutbox() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini"))
                .andExpect(status().isCreated())
                .andReturn();
        String location = created.getResponse().getHeader("Location");
        assertNotNull(location);
        String rosterId = location.substring(location.lastIndexOf('/') + 1);

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from outbox where aggregate_id = ? and event_type = 'RosterSolved'",
                Integer.class, rosterId));

        List<ConsumerRecord<String, String>> received = consumeKey(rosterId, Duration.ofSeconds(60));
        assertEquals(1, received.size(), "exactly one RosterSolved for the roster");
        assertTrue(received.get(0).value().contains("\"eventType\": \"RosterSolved\""), received.get(0).value());

        // The relay marks the row after the broker ack; allow it a moment to commit.
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        int unpublished;
        do {
            unpublished = jdbc.queryForObject(
                    "select count(*) from outbox where aggregate_id = ? and published_at is null", Integer.class, rosterId);
            if (unpublished > 0) {
                Thread.sleep(200);
            }
        } while (unpublished > 0 && System.nanoTime() < deadline);
        assertEquals(0, unpublished, "outbox row must be marked published");
    }

    private static List<ConsumerRecord<String, String>> consumeKey(String key, Duration timeout) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "rota-api-test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> received = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(TOPIC));
            long deadline = System.nanoTime() + timeout.toNanos();
            long graceUntil = Long.MAX_VALUE;
            while (System.nanoTime() < Math.min(deadline, graceUntil)) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        received.add(record);
                    }
                }
                if (graceUntil == Long.MAX_VALUE && !received.isEmpty()) {
                    graceUntil = System.nanoTime() + Duration.ofSeconds(2).toNanos();
                }
            }
        }
        return received;
    }
}
