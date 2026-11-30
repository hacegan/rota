package dev.rota.bootstrap;

import dev.rota.domain.RosterSolved;
import dev.rota.messaging.OutboxPollingLoop;
import dev.rota.persistence.OutboxEventWriter;
import dev.rota.persistence.TransactionalUnitOfWork;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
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
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P11: Debezium CDC publishes the outbox (ADR 0003). Real PostgreSQL with logical WAL, real Kafka
 * and real Kafka Connect (debezium/connect), all Testcontainers on one network. The API runs with
 * profiles postgres,events and {@code rota.outbox.relay=cdc}, so the in-process poller is off and
 * every record on the routed topic came from Debezium.
 *
 * <ol>
 *   <li>the repo's platform/connect/outbox-connector.json registers and runs;</li>
 *   <li>solve roster -> the event lands on the routed topic while the poller is disabled;</li>
 *   <li>exactly one Kafka record per outbox row (no duplicates);</li>
 *   <li>a rolled-back transaction produces no event.</li>
 * </ol>
 */
@SpringBootTest
@ActiveProfiles({"postgres", "events"})
class CdcOutboxApiTest {

    /** Must match VERSIONS.md and platform/compose/*.yml (checked by verify_p11). */
    static final String POSTGRES_IMAGE = "postgres:19.0";
    static final String KAFKA_IMAGE = "apache/kafka:4.4.0";
    static final String CONNECT_IMAGE = "debezium/connect:3.0.0.Final";

    /** EventRouter route.topic.replacement "rota.${routedByValue}.events" with aggregate_type Roster. */
    static final String ROUTED_TOPIC = "rota.Roster.events";
    static final String CONNECTOR = "rota-outbox-test";
    static final String DB = "rota_cdc_test";
    static final String DB_USER = "rota";
    static final String DB_PASSWORD = "rota-test-only";

    static final Network NETWORK = Network.newNetwork();

    @SuppressWarnings("resource") // stopped by Testcontainers' Ryuk when the test JVM ends
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse(POSTGRES_IMAGE))
            .withNetwork(NETWORK)
            .withNetworkAliases("postgres")
            .withEnv("POSTGRES_DB", DB)
            .withEnv("POSTGRES_USER", DB_USER)
            .withEnv("POSTGRES_PASSWORD", DB_PASSWORD)
            // same settings as platform/compose/postgres.yml
            .withCommand("postgres", "-c", "wal_level=logical", "-c", "max_wal_senders=10",
                    "-c", "max_replication_slots=10")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    /** UNVERIFIED (QUESTIONS.md P11 T1): withListener adds a listener reachable as kafka:19092 on NETWORK. */
    @SuppressWarnings("resource")
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse(KAFKA_IMAGE))
            .withNetwork(NETWORK)
            .withNetworkAliases("kafka")
            .withListener("kafka:19092");

    @SuppressWarnings("resource")
    static final GenericContainer<?> CONNECT = new GenericContainer<>(DockerImageName.parse(CONNECT_IMAGE))
            .withNetwork(NETWORK)
            .withEnv("BOOTSTRAP_SERVERS", "kafka:19092")
            .withEnv("GROUP_ID", "rota-connect-test")
            .withEnv("CONFIG_STORAGE_TOPIC", "rota_connect_test_configs")
            .withEnv("OFFSET_STORAGE_TOPIC", "rota_connect_test_offsets")
            .withEnv("STATUS_STORAGE_TOPIC", "rota_connect_test_statuses")
            .withEnv("CONNECT_CONFIG_STORAGE_REPLICATION_FACTOR", "1")
            .withEnv("CONNECT_OFFSET_STORAGE_REPLICATION_FACTOR", "1")
            .withEnv("CONNECT_STATUS_STORAGE_REPLICATION_FACTOR", "1")
            .withExposedPorts(8083)
            .waitingFor(Wait.forHttp("/connectors").forPort(8083).forStatusCode(200)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    static {
        POSTGRES.start();
        KAFKA.start();
        CONNECT.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("rota.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/" + DB);
        registry.add("rota.datasource.username", () -> DB_USER);
        registry.add("rota.datasource.password", () -> DB_PASSWORD);
        registry.add("rota.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("rota.outbox.relay", () -> "cdc");
        // fast ticks: if the poller were (wrongly) running, the tests would see duplicates quickly
        registry.add("rota.outbox.poll-interval", () -> "PT0.2S");
    }

    private static final Pattern RUNNING = Pattern.compile("\"state\"\\s*:\\s*\"RUNNING\"");
    private static final Pattern FAILED = Pattern.compile("\"state\"\\s*:\\s*\"FAILED\"");
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static int registrationStatus;
    private static String lastConnectorStatus = "";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private OutboxPollingLoop pollingLoop;

    @Autowired
    private TransactionalUnitOfWork unitOfWork;

    @Autowired
    private OutboxEventWriter outbox;

    private MockMvc mockMvc;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc = new JdbcTemplate(dataSource);
        registerConnectorOnce(jdbc);
    }

    // --- test 1 ---------------------------------------------------------------------------------

    @Test
    void connectorRegistersAndStreams() {
        assertTrue(registrationStatus == 200 || registrationStatus == 201, "PUT config HTTP " + registrationStatus);
        assertTrue(RUNNING.matcher(lastConnectorStatus).results().count() >= 2,
                "connector and task RUNNING: " + lastConnectorStatus);
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "select active from pg_replication_slots where slot_name = 'rota_outbox'", Boolean.class));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from pg_publication_tables where pubname = 'rota_outbox_publication' "
                        + "and schemaname = 'public' and tablename = 'outbox'", Integer.class));
    }

    // --- test 2 ---------------------------------------------------------------------------------

    @Test
    void solveLandsOnRoutedTopicWithPollerDisabled() throws Exception {
        assertFalse(pollingLoop.enabled(), "rota.outbox.relay=cdc must disable the poller");

        String rosterId = solve("mini");
        String eventId = eventIdOf(rosterId);

        List<ConsumerRecord<String, String>> received = consumeUntil(r -> rosterId.equals(r.key()), Duration.ofSeconds(90));
        List<ConsumerRecord<String, String>> forRoster = received.stream().filter(r -> rosterId.equals(r.key())).toList();
        assertEquals(1, forRoster.size(), "one event for the roster");
        ConsumerRecord<String, String> record = forRoster.get(0);
        assertEquals(eventId, header(record, "eventId"), "event id propagated as header (idempotency)");
        assertEquals("RosterSolved", header(record, "eventType"));
        assertTrue(record.value().contains("RosterSolved") && record.value().contains(rosterId), record.value());
        // published by Debezium, not by the poller: the poller would have set published_at
        assertNull(jdbc.queryForObject("select published_at from outbox where id = ?::uuid", Object.class, eventId));
    }

    // --- test 3 ---------------------------------------------------------------------------------

    @Test
    void exactlyOneEventPerOutboxRow() throws Exception {
        List<String> rosterIds = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            rosterIds.add(solve("mini"));
        }
        rosterIds.add(repair("sick"));
        List<String> eventIds = new ArrayList<>();
        for (String rosterId : rosterIds) {
            eventIds.add(eventIdOf(rosterId));
        }

        String last = rosterIds.get(rosterIds.size() - 1);
        List<ConsumerRecord<String, String>> received = consumeUntil(r -> last.equals(r.key()), Duration.ofSeconds(90));

        Map<String, Integer> perEventId = new HashMap<>();
        for (ConsumerRecord<String, String> record : received) {
            String id = header(record, "eventId");
            assertNotNull(id, "every routed record carries the eventId header");
            perEventId.merge(id, 1, Integer::sum);
        }
        for (String eventId : eventIds) {
            assertEquals(1, perEventId.getOrDefault(eventId, 0), "outbox row " + eventId + " published exactly once");
        }
        perEventId.forEach((id, count) -> assertEquals(1, count, "duplicate on the topic for " + id));
        int outboxRows = jdbc.queryForObject("select count(*) from outbox", Integer.class);
        assertEquals(outboxRows, perEventId.size(), "topic records = outbox rows (one each)");
    }

    // --- test 4 ---------------------------------------------------------------------------------

    @Test
    void rolledBackTransactionProducesNoEvent() throws Exception {
        String rolledBack = "r-rollback-" + UUID.randomUUID();
        assertThrows(IllegalStateException.class, () -> unitOfWork.run(() -> {
            outbox.emit(new RosterSolved(rolledBack, "mini", 0, 0, 0, 1, 0, Instant.now()));
            throw new IllegalStateException("crash before commit");
        }));
        assertEquals(0, jdbc.queryForObject("select count(*) from outbox where aggregate_id = ?", Integer.class, rolledBack));

        // A committed marker after the rollback: pgoutput streams committed transactions in commit
        // order, so once the marker is on the topic, anything from the rolled-back one would be too.
        String marker = solve("mini");
        List<ConsumerRecord<String, String>> received = consumeUntil(r -> marker.equals(r.key()), Duration.ofSeconds(90));

        assertTrue(received.stream().anyMatch(r -> marker.equals(r.key())), "marker event must arrive");
        assertTrue(received.stream().noneMatch(r -> rolledBack.equals(r.key())), "rolled-back event must not appear");
    }

    // --- helpers --------------------------------------------------------------------------------

    private String solve(String fixture) throws Exception {
        return idFromLocation(mockMvc.perform(post("/api/rosters/solve").param("fixture", fixture))
                .andExpect(status().isCreated()).andReturn());
    }

    private String repair(String fixture) throws Exception {
        return idFromLocation(mockMvc.perform(post("/api/rosters/repair").param("fixture", fixture))
                .andExpect(status().isCreated()).andReturn());
    }

    private static String idFromLocation(MvcResult result) {
        String location = result.getResponse().getHeader("Location");
        assertNotNull(location);
        return location.substring(location.lastIndexOf('/') + 1);
    }

    private String eventIdOf(String rosterId) {
        return jdbc.queryForObject("select id::text from outbox where aggregate_id = ?", String.class, rosterId);
    }

    /**
     * PUTs the repo's connector config (placeholders filled for the test containers) once, then
     * waits until connector + task are RUNNING and the replication slot is active, so rows written
     * by the tests are streamed (snapshot.mode=no_data streams only changes after the slot exists).
     */
    private static synchronized void registerConnectorOnce(JdbcTemplate jdbc) throws Exception {
        if (registrationStatus != 0) {
            return;
        }
        String config = Files.readString(connectorConfigFile(), StandardCharsets.UTF_8)
                .replace("__POSTGRES_HOST__", "postgres")
                .replace("__POSTGRES_PORT__", "5432")
                .replace("__POSTGRES_DB__", DB)
                .replace("__POSTGRES_USER__", DB_USER)
                .replace("__POSTGRES_PASSWORD__", DB_PASSWORD);
        String base = "http://" + CONNECT.getHost() + ":" + CONNECT.getMappedPort(8083);
        HttpResponse<String> put = HTTP.send(HttpRequest.newBuilder(URI.create(base + "/connectors/" + CONNECTOR + "/config"))
                        .header("Content-Type", "application/json")
                        .PUT(HttpRequest.BodyPublishers.ofString(config))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        registrationStatus = put.statusCode();
        if (registrationStatus != 200 && registrationStatus != 201) {
            throw new IllegalStateException("connector PUT failed: HTTP " + registrationStatus + " " + put.body());
        }

        long deadline = System.nanoTime() + Duration.ofMinutes(2).toNanos();
        boolean slotActive = false;
        while (System.nanoTime() < deadline) {
            lastConnectorStatus = HTTP.send(HttpRequest.newBuilder(URI.create(base + "/connectors/" + CONNECTOR + "/status"))
                    .GET().build(), HttpResponse.BodyHandlers.ofString()).body();
            if (FAILED.matcher(lastConnectorStatus).find()) {
                throw new IllegalStateException("connector FAILED: " + lastConnectorStatus);
            }
            Boolean active = jdbc.query("select active from pg_replication_slots where slot_name = 'rota_outbox'",
                    rs -> rs.next() ? rs.getBoolean(1) : null);
            slotActive = Boolean.TRUE.equals(active);
            if (slotActive && RUNNING.matcher(lastConnectorStatus).results().count() >= 2) {
                return;
            }
            Thread.sleep(1000);
        }
        throw new IllegalStateException("connector not streaming in time (slot active=" + slotActive + "): "
                + lastConnectorStatus);
    }

    /** Walks up from the working directory (bootstrap/ under Maven) to the repo's connector config. */
    private static Path connectorConfigFile() throws IOException {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("platform").resolve("connect").resolve("outbox-connector.json");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        throw new IOException("platform/connect/outbox-connector.json not found above " + Path.of("").toAbsolutePath());
    }

    /**
     * Reads the routed topic from the beginning with a fresh group until a record matches
     * {@code stop}, then 3 s more so late duplicates are counted too.
     */
    private static List<ConsumerRecord<String, String>> consumeUntil(Predicate<ConsumerRecord<String, String>> stop,
                                                                    Duration timeout) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "rota-cdc-test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> received = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(ROUTED_TOPIC));
            long deadline = System.nanoTime() + timeout.toNanos();
            long graceUntil = Long.MAX_VALUE;
            while (System.nanoTime() < Math.min(deadline, graceUntil)) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    received.add(record);
                    if (graceUntil == Long.MAX_VALUE && stop.test(record)) {
                        graceUntil = System.nanoTime() + Duration.ofSeconds(3).toNanos();
                    }
                }
            }
        }
        return received;
    }

    /** Header as text; tolerates a JSON-quoted string (UNVERIFIED P11 T4: header converter format). */
    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null) {
            return null;
        }
        String value = new String(header.value(), StandardCharsets.UTF_8);
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        return value;
    }
}
