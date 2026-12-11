package dev.rota.bootstrap;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P27 chaos drill 1: the broker dies mid-flow. Kafka is frozen (docker pause: the broker process stops
 * answering, connections hang, exactly what a dead broker looks like to clients) BEFORE a solve. The
 * solve still succeeds and the roster is stored; its outbox row stays unpublished (the relay's attempts
 * fail and are counted). When the broker comes back, the same row is published and marked: no event lost.
 * Delivery is at-least-once, so the test accepts duplicates of the SAME event id (drill 3 shows the
 * consumer applies it once) but requires the event to arrive.
 */
@SpringBootTest
@ActiveProfiles({"postgres", "events"})
class ChaosKafkaDownTest {

    static final String TOPIC = "rota.roster-events.chaos-kafka";

    @SuppressWarnings("resource")
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse(EventsProfileApiTest.POSTGRES_IMAGE))
            .withEnv("POSTGRES_DB", "rota_chaos_kafka")
            .withEnv("POSTGRES_USER", "rota")
            .withEnv("POSTGRES_PASSWORD", "rota-test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    @SuppressWarnings("resource")
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse(EventsProfileApiTest.KAFKA_IMAGE));

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("rota.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/rota_chaos_kafka");
        registry.add("rota.datasource.username", () -> "rota");
        registry.add("rota.datasource.password", () -> "rota-test-only");
        registry.add("rota.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("rota.events.topic", () -> TOPIC);
        registry.add("rota.outbox.poll-interval", () -> "PT0.5S");
        registry.add("rota.kafka.max-block", () -> "PT2S");
        registry.add("rota.kafka.send-timeout", () -> "PT3S");
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private DataSource dataSource;

    @Test
    void brokerDownMidSolveLosesNothing() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        KAFKA.getDockerClient().pauseContainerCmd(KAFKA.getContainerId()).exec();
        String rosterId;
        try {
            String location = mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini"))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse().getHeader("Location");
            assertNotNull(location);
            rosterId = location.substring(location.lastIndexOf('/') + 1);
            mockMvc.perform(get(location)).andExpect(status().isOk()); // the roster is saved

            Thread.sleep(6_000); // several relay polls against the dead broker
            Map<String, Object> row = jdbc.queryForMap(
                    "select published_at, attempts from outbox where aggregate_id = ? and event_type = 'RosterSolved'", rosterId);
            assertEquals(null, row.get("published_at"), "nothing is marked published while the broker is down");
            assertTrue(((Number) row.get("attempts")).intValue() >= 1, "failed publish attempts are counted: " + row);
        } finally {
            KAFKA.getDockerClient().unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }

        String eventId = jdbc.queryForObject(
                "select id::text from outbox where aggregate_id = ? and event_type = 'RosterSolved'", String.class, rosterId);
        long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
        int unpublished = 1;
        while (unpublished > 0 && System.nanoTime() < deadline) {
            Thread.sleep(500);
            unpublished = jdbc.queryForObject(
                    "select count(*) from outbox where aggregate_id = ? and published_at is null", Integer.class, rosterId);
        }
        assertEquals(0, unpublished, "after recovery the same outbox row is published");

        List<ConsumerRecord<String, String>> received = consume(rosterId, Duration.ofSeconds(30));
        assertFalse(received.isEmpty(), "the event reached Kafka: no data loss");
        Set<String> eventIds = received.stream().map(r -> header(r, "eventId")).collect(Collectors.toSet());
        assertEquals(Set.of(eventId), eventIds, "only the stored event, possibly redelivered (at-least-once)");
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static List<ConsumerRecord<String, String>> consume(String key, Duration timeout) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "rota-chaos-" + UUID.randomUUID());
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
                    graceUntil = System.nanoTime() + Duration.ofSeconds(3).toNanos();
                }
            }
        }
        return received;
    }
}
