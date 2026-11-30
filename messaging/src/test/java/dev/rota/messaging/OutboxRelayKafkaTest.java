package dev.rota.messaging;

import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.domain.RosterSolved;
import dev.rota.domain.TimeRange;
import dev.rota.persistence.OutboxEventWriter;
import dev.rota.persistence.PersistenceConfiguration;
import dev.rota.persistence.PostgresRosterRepository;
import dev.rota.persistence.TransactionalUnitOfWork;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P10 tests 2-4 against real PostgreSQL and real Kafka (Testcontainers): the relay publishes and a
 * consumer receives; with Kafka down the roster is kept and the outbox row stays unpublished until
 * a later poll; concurrent relays never publish the same row twice (FOR UPDATE SKIP LOCKED).
 * Scheduled polling is off here; the tests call {@link OutboxRelay#publishBatch()} directly.
 */
@SpringJUnitConfig({PersistenceConfiguration.class, MessagingConfiguration.class})
@ActiveProfiles({"postgres", "events"})
class OutboxRelayKafkaTest {

    /** Must match VERSIONS.md and the compose files (checked by verify_p10). */
    static final String POSTGRES_IMAGE = "postgres:19.0";
    static final String KAFKA_IMAGE = "apache/kafka:4.4.0";
    static final String TOPIC = "rota.roster-events.test";

    @SuppressWarnings("resource") // stopped by Testcontainers' Ryuk when the test JVM ends
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse(POSTGRES_IMAGE))
            .withEnv("POSTGRES_DB", "rota_relay_test")
            .withEnv("POSTGRES_USER", "rota")
            .withEnv("POSTGRES_PASSWORD", "rota-test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    @SuppressWarnings("resource")
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse(KAFKA_IMAGE));

    static {
        POSTGRES.start();
        KAFKA.start();
        Properties admin = new Properties();
        admin.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        try (Admin client = Admin.create(admin)) {
            client.createTopics(List.of(new NewTopic(TOPIC, 1, (short) 1))).all().get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("could not create test topic " + TOPIC, e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("rota.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/rota_relay_test");
        registry.add("rota.datasource.username", () -> "rota");
        registry.add("rota.datasource.password", () -> "rota-test-only");
        registry.add("rota.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("rota.events.topic", () -> TOPIC);
        registry.add("rota.outbox.polling-enabled", () -> "false");
        registry.add("rota.outbox.batch-size", () -> "10");
    }

    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
    private static final TimeRange SLOT = new TimeRange(Instant.parse("2026-11-23T05:00:00Z"),
            Instant.parse("2026-11-23T11:00:00Z"));

    @Autowired
    private OutboxRelay relay;

    @Autowired
    private KafkaEventSender kafkaSender;

    @Autowired
    private PostgresRosterRepository rosters;

    @Autowired
    private TransactionalUnitOfWork unitOfWork;

    @Autowired
    private OutboxEventWriter outbox;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanOutbox() {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.update("delete from outbox");
    }

    // --- test 2 ---------------------------------------------------------------------------------

    @Test
    void relayPublishesAndConsumerReceivesTheEvent() {
        String rosterId = storeRosterWithEvent();
        String eventId = eventIdOf(rosterId);

        OutboxRelay.BatchResult result = relay.publishBatch();

        assertEquals(new OutboxRelay.BatchResult(1, 0), result);
        assertNotNull(jdbc.queryForObject("select published_at from outbox where id = ?::uuid", Object.class, eventId));

        List<ConsumerRecord<String, String>> received = consume(Set.of(eventId), Duration.ofSeconds(30));
        assertEquals(1, received.size());
        ConsumerRecord<String, String> record = received.get(0);
        assertEquals(rosterId, record.key());
        assertEquals("RosterSolved", header(record, KafkaEventSender.HEADER_EVENT_TYPE));
        assertTrue(record.value().contains("\"eventId\": \"" + eventId + "\""), record.value());
        assertTrue(record.value().contains("\"rosterId\": \"" + rosterId + "\""), record.value());
    }

    // --- test 3 ---------------------------------------------------------------------------------

    @Test
    void kafkaDownKeepsRosterAndUnpublishedRowThenPublishesLater() throws Exception {
        String rosterId = storeRosterWithEvent();
        String eventId = eventIdOf(rosterId);

        DefaultKafkaProducerFactory<String, String> deadFactory = new DefaultKafkaProducerFactory<>(
                MessagingConfiguration.producerProperties("127.0.0.1:" + closedPort(), Duration.ofSeconds(2),
                        Duration.ofSeconds(1)));
        try {
            OutboxRelay downRelay = new OutboxRelay(dataSource, transactionManager,
                    new KafkaEventSender(new KafkaTemplate<>(deadFactory), TOPIC, Duration.ofSeconds(3)), 10);

            assertEquals(new OutboxRelay.BatchResult(0, 1), downRelay.publishBatch());
        } finally {
            deadFactory.destroy();
        }

        assertTrue(rosters.findById(rosterId).isPresent(), "roster must be saved although Kafka is down");
        Map<String, Object> row = jdbc.queryForMap("select published_at, attempts from outbox where id = ?::uuid", eventId);
        assertNull(row.get("published_at"), "row must stay unpublished");
        assertEquals(1, ((Number) row.get("attempts")).intValue());

        // Kafka reachable again: the same row is published, nothing lost.
        assertEquals(new OutboxRelay.BatchResult(1, 0), relay.publishBatch());
        assertEquals(1, consume(Set.of(eventId), Duration.ofSeconds(30)).size());
    }

    // --- test 4 ---------------------------------------------------------------------------------

    /** Deterministic SKIP LOCKED proof: B never sees the rows A holds locked. */
    @Test
    void skipLockedHidesRowsHeldByAnotherPoller() throws Exception {
        List<String> eventIds = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            eventIds.add(eventIdOf(storeRosterWithEvent()));
        }
        CountDownLatch firstSendStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        EventSender holdingSender = record -> {
            firstSendStarted.countDown();
            if (!release.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test latch timed out");
            }
            kafkaSender.send(record);
        };
        OutboxRelay relayA = new OutboxRelay(dataSource, transactionManager, holdingSender, 3);
        OutboxRelay relayB = new OutboxRelay(dataSource, transactionManager, kafkaSender, 10);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<OutboxRelay.BatchResult> resultA = pool.submit(relayA::publishBatch);
            assertTrue(firstSendStarted.await(30, TimeUnit.SECONDS), "relay A did not lock its batch");

            // A holds the 3 oldest rows locked; B must skip them and take the other 3.
            OutboxRelay.BatchResult resultB = relayB.publishBatch();
            assertEquals(new OutboxRelay.BatchResult(3, 0), resultB);
            for (String held : eventIds.subList(0, 3)) {
                assertNull(jdbc.queryForObject("select published_at from outbox where id = ?::uuid", Object.class, held));
            }

            release.countDown();
            assertEquals(new OutboxRelay.BatchResult(3, 0), resultA.get(60, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        assertEquals(0, jdbc.queryForObject("select count(*) from outbox where published_at is null", Integer.class));
        assertExactlyOnce(eventIds);
    }

    /** Load variant: 4 pollers race over 30 rows; every row is published by exactly one of them. */
    @Test
    void concurrentPollersPublishEachRowOnce() throws Exception {
        List<String> eventIds = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            eventIds.add(eventIdOf(storeRosterWithEvent()));
        }
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Integer>> pollers = new ArrayList<>();
            for (int p = 0; p < 4; p++) {
                OutboxRelay poller = new OutboxRelay(dataSource, transactionManager, kafkaSender, 4);
                pollers.add(pool.submit(() -> {
                    int published = 0;
                    OutboxRelay.BatchResult result;
                    do {
                        result = poller.publishBatch();
                        published += result.published();
                    } while (result.published() > 0);
                    return published;
                }));
            }
            int total = 0;
            for (Future<Integer> poller : pollers) {
                total += poller.get(120, TimeUnit.SECONDS);
            }
            assertEquals(30, total, "each row published by exactly one poller");
        } finally {
            pool.shutdownNow();
        }

        assertEquals(0, jdbc.queryForObject("select count(*) from outbox where published_at is null", Integer.class));
        assertExactlyOnce(eventIds);
    }

    // --- helpers --------------------------------------------------------------------------------

    /** Saves a roster and its RosterSolved event in one transaction (the P10 write path). */
    private String storeRosterWithEvent() {
        String id = rosters.nextId();
        Roster roster = new Roster(id, "mini", Roster.Operation.SOLVE, ZONE,
                new RosterPlan(new RosterPlan.ScoreSummary(0, 0, -5),
                        List.of(new RosterPlan.Assignment("S01#0", SLOT, "barista", "E1")),
                        List.of(), List.of(), List.of()));
        unitOfWork.run(() -> {
            rosters.save(roster);
            outbox.emit(new RosterSolved(id, "mini", 0, 0, -5, 1, 0, Instant.now()));
            return null;
        });
        return id;
    }

    private String eventIdOf(String rosterId) {
        return jdbc.queryForObject("select id::text from outbox where aggregate_id = ?", String.class, rosterId);
    }

    private void assertExactlyOnce(List<String> eventIds) {
        List<ConsumerRecord<String, String>> received = consume(new LinkedHashSet<>(eventIds), Duration.ofSeconds(60));
        Map<String, Integer> counts = new HashMap<>();
        for (ConsumerRecord<String, String> record : received) {
            counts.merge(header(record, KafkaEventSender.HEADER_EVENT_ID), 1, Integer::sum);
        }
        for (String eventId : eventIds) {
            assertEquals(1, counts.getOrDefault(eventId, 0), "event " + eventId + " must arrive exactly once");
        }
    }

    /**
     * Reads the topic from the beginning with a fresh group and keeps the records whose eventId is
     * wanted. After all wanted ids arrived it keeps polling 2 s more, so duplicates are counted too.
     */
    private static List<ConsumerRecord<String, String>> consume(Set<String> wantedEventIds, Duration timeout) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "rota-test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> received = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(TOPIC));
            long deadline = System.nanoTime() + timeout.toNanos();
            long graceUntil = Long.MAX_VALUE;
            while (System.nanoTime() < Math.min(deadline, graceUntil)) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    String eventId = header(record, KafkaEventSender.HEADER_EVENT_ID);
                    if (wantedEventIds.contains(eventId)) {
                        received.add(record);
                        seen.add(eventId);
                    }
                }
                if (graceUntil == Long.MAX_VALUE && seen.containsAll(wantedEventIds)) {
                    graceUntil = System.nanoTime() + Duration.ofSeconds(2).toNanos();
                }
            }
        }
        return received;
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    /** A local port with nothing listening: "Kafka down". */
    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
