package dev.rota.bootstrap;

import dev.rota.projection.ReadRosterStore;
import dev.rota.search.SearchIndex;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.GenericContainer;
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
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P13 Elasticsearch search projection, profiles postgres,events,search: rosters solved through the
 * API are published by the P10 poller and indexed by the search consumer (own group).
 * Real PostgreSQL + Kafka + Elasticsearch (Testcontainers).
 *
 * <ol>
 *   <li>event -> document indexed (id = roster id);</li>
 *   <li>duplicate event -> still exactly one document (same id overwritten);</li>
 *   <li>search by employee and date range returns the roster; a range elsewhere does not
 *       (plus regression tests: employee only, date range only, combined);</li>
 *   <li>reindex rebuilds the index from the read model after the documents were deleted.</li>
 * </ol>
 */
@SpringBootTest
@ActiveProfiles({"postgres", "events", "search"})
class SearchApiTest {

    /** Must match VERSIONS.md and platform/compose/*.yml (checked by verify_p13). */
    static final String POSTGRES_IMAGE = "postgres:19.0";
    static final String KAFKA_IMAGE = "apache/kafka:4.4.0";
    /** Read from VERSIONS.md at run time: the Elasticsearch tag is never written in code (QUESTIONS P13 X1). */
    static final String ELASTICSEARCH_IMAGE = "elasticsearch:" + versionsTag("elasticsearch");
    static final String TOPIC = "rota.Roster.events";

    @SuppressWarnings("resource") // stopped by Testcontainers' Ryuk when the test JVM ends
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse(POSTGRES_IMAGE))
            .withEnv("POSTGRES_DB", "rota_search_test")
            .withEnv("POSTGRES_USER", "rota")
            .withEnv("POSTGRES_PASSWORD", "rota-test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    @SuppressWarnings("resource")
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse(KAFKA_IMAGE));

    /** Same dev-only settings as platform/compose/elasticsearch.yml (security off, single node). */
    @SuppressWarnings("resource")
    static final GenericContainer<?> ELASTICSEARCH = new GenericContainer<>(DockerImageName.parse(ELASTICSEARCH_IMAGE))
            .withEnv("discovery.type", "single-node")
            .withEnv("xpack.security.enabled", "false")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx1g")
            .withExposedPorts(9200)
            .waitingFor(Wait.forHttp("/_cluster/health?wait_for_status=yellow&timeout=50s").forPort(9200)
                    .forStatusCode(200).withStartupTimeout(Duration.ofMinutes(4)));

    static final HttpClient HTTP = HttpClient.newHttpClient();

    static {
        POSTGRES.start();
        KAFKA.start();
        ELASTICSEARCH.start();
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
                + POSTGRES.getMappedPort(5432) + "/rota_search_test");
        registry.add("rota.datasource.username", () -> "rota");
        registry.add("rota.datasource.password", () -> "rota-test-only");
        registry.add("rota.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("rota.events.topic", () -> TOPIC);
        registry.add("rota.outbox.poll-interval", () -> "PT0.2S");
        registry.add("rota.search.elasticsearch-url", SearchApiTest::esUrl);
        registry.add("rota.search.group-id", () -> "rota-search-test-" + UUID.randomUUID());
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private MockMvc mockMvc;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        jdbc = new JdbcTemplate(dataSource);
    }

    // --- test 1 ---------------------------------------------------------------------------------

    @Test
    void eventIndexesDocument() throws Exception {
        String rosterId = solve();

        // _source comes back as stored (jsonb text has a space after ':'), so compare without spaces
        String document = compact(awaitDocument(rosterId));
        assertTrue(document.contains("\"_id\":\"" + rosterId + "\""), document);
        assertTrue(document.contains("\"lastEventType\":\"RosterSolved\""), document);
        assertTrue(document.contains("\"employeeIds\":["), document);
        assertTrue(document.contains("\"assignments\":[{"), document);
    }

    // --- test 2 ---------------------------------------------------------------------------------

    @Test
    void duplicateEventKeepsExactlyOneDocument() throws Exception {
        String rosterId = solve();
        int versionBefore = version(awaitDocument(rosterId));

        // redeliver the roster's event: same key, payload and eventId header
        Map<String, Object> outbox = jdbc.queryForMap(
                "select id::text as id, event_type, payload::text as payload from outbox where aggregate_id = ?", rosterId);
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            ProducerRecord<String, String> record = new ProducerRecord<>(TOPIC, rosterId, (String) outbox.get("payload"));
            record.headers().add("eventId", ((String) outbox.get("id")).getBytes(StandardCharsets.UTF_8));
            record.headers().add("eventType", ((String) outbox.get("event_type")).getBytes(StandardCharsets.UTF_8));
            producer.send(record).get(30, TimeUnit.SECONDS);
        }

        // the duplicate was consumed once the same document was written again
        await(() -> version(es("GET", "/" + SearchIndex.INDEX + "/_doc/" + rosterId).body()) > versionBefore,
                Duration.ofSeconds(60), "duplicate event processed");
        String count = compact(es("POST", "/" + SearchIndex.INDEX + "/_count",
                "{\"query\":{\"term\":{\"rosterId\":\"" + rosterId + "\"}}}").body());
        assertTrue(count.contains("\"count\":1,") || count.endsWith("\"count\":1}"), count);
    }

    // --- test 3 ---------------------------------------------------------------------------------

    @Test
    void searchByEmployeeAndDateRange() throws Exception {
        String rosterId = solve();
        awaitSearchable(rosterId);
        String employeeId = jdbc.queryForObject(
                "select employee_id from assignment where roster_id = ? order by position limit 1", String.class, rosterId);
        OffsetDateTime start = jdbc.queryForObject(
                "select start_at from assignment where roster_id = ? order by position limit 1", OffsetDateTime.class, rosterId);
        assertNotNull(start);

        mockMvc.perform(get("/api/search/rosters").param("employeeId", employeeId)
                        .param("from", start.minusMinutes(30).toString()).param("to", start.plusMinutes(30).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosters[*].rosterId", hasItem(rosterId)))
                .andExpect(jsonPath("$.total", greaterThanOrEqualTo(1)));

        // same employee, a range where the roster has no shift
        mockMvc.perform(get("/api/search/rosters").param("employeeId", employeeId)
                        .param("from", "2000-01-01T00:00Z").param("to", "2000-01-02T00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosters[?(@.rosterId == '" + rosterId + "')]").isEmpty());

        mockMvc.perform(get("/api/search/rosters").param("from", "yesterday"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_parameter"));
    }

    // --- regression (P13 fix): each criterion alone, then combined --------------------------------

    @Test
    void searchByEmployeeOnly() throws Exception {
        String rosterId = solve();
        awaitSearchable(rosterId);
        String employeeId = firstAssignment(rosterId, "employee_id", String.class);

        mockMvc.perform(get("/api/search/rosters").param("employeeId", employeeId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosters[*].rosterId", hasItem(rosterId)));

        mockMvc.perform(get("/api/search/rosters").param("employeeId", "no-such-employee-" + UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosters[?(@.rosterId == '" + rosterId + "')]").isEmpty());
    }

    @Test
    void searchByDateRangeOnly() throws Exception {
        String rosterId = solve();
        awaitSearchable(rosterId);
        OffsetDateTime start = firstAssignment(rosterId, "start_at", OffsetDateTime.class);

        mockMvc.perform(get("/api/search/rosters")
                        .param("from", start.minusMinutes(30).toString()).param("to", start.plusMinutes(30).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosters[*].rosterId", hasItem(rosterId)));

        mockMvc.perform(get("/api/search/rosters").param("from", "2000-01-01T00:00Z").param("to", "2000-01-02T00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosters[?(@.rosterId == '" + rosterId + "')]").isEmpty());
    }

    @Test
    void searchByEmployeeAndDateRangeCombined() throws Exception {
        String rosterId = solve();
        awaitSearchable(rosterId);
        String employeeId = firstAssignment(rosterId, "employee_id", String.class);
        OffsetDateTime start = firstAssignment(rosterId, "start_at", OffsetDateTime.class);
        // window given in another offset than the stored one: the bound is an instant, not a wall clock
        OffsetDateTime from = start.minusMinutes(30).withOffsetSameInstant(ZoneOffset.ofHours(-5));
        OffsetDateTime to = start.plusMinutes(30).withOffsetSameInstant(ZoneOffset.ofHours(9));

        mockMvc.perform(get("/api/search/rosters").param("employeeId", employeeId)
                        .param("from", from.toString()).param("to", to.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosters[*].rosterId", hasItem(rosterId)));

        // right employee, wrong window; right window, unknown employee
        mockMvc.perform(get("/api/search/rosters").param("employeeId", employeeId)
                        .param("from", start.plusYears(5).toString()).param("to", start.plusYears(5).plusHours(1).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosters[?(@.rosterId == '" + rosterId + "')]").isEmpty());
        mockMvc.perform(get("/api/search/rosters").param("employeeId", "no-such-employee-" + UUID.randomUUID())
                        .param("from", from.toString()).param("to", to.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosters[?(@.rosterId == '" + rosterId + "')]").isEmpty());
    }

    // --- test 4 ---------------------------------------------------------------------------------

    @Test
    void reindexRebuildsFromReadModel() throws Exception {
        String a = solve();
        String b = solve();
        awaitDocument(a);
        awaitDocument(b);
        // the P12 projector fills the read model from the same outbox events (no Redis needed)
        ReadRosterStore readModel = new ReadRosterStore(dataSource, transactionManager);
        for (Map<String, Object> row : jdbc.queryForList(
                "select id::text as id, event_type, payload::text as payload from outbox")) {
            readModel.apply((String) row.get("id"), (String) row.get("event_type"), (String) row.get("payload"));
        }
        int readModelRows = jdbc.queryForObject("select count(*) from read_roster", Integer.class);

        es("DELETE", "/" + SearchIndex.INDEX);
        assertEquals(404, es("GET", "/" + SearchIndex.INDEX + "/_doc/" + a).statusCode(), "documents deleted");

        mockMvc.perform(post("/api/search/reindex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.indexed").value(readModelRows));

        assertTrue(compact(es("GET", "/" + SearchIndex.INDEX + "/_doc/" + a).body()).contains("\"found\":true"));
        assertTrue(compact(es("GET", "/" + SearchIndex.INDEX + "/_doc/" + b).body()).contains("\"found\":true"));
        String count = compact(es("POST", "/" + SearchIndex.INDEX + "/_count", "{\"query\":{\"match_all\":{}}}").body());
        assertTrue(count.contains("\"count\":" + readModelRows + ","), count);
        mockMvc.perform(get("/api/search/rosters").param("q", a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rosters[*].rosterId", hasItem(a)));
    }

    // --- helpers --------------------------------------------------------------------------------

    private String solve() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini"))
                .andExpect(status().isCreated()).andReturn();
        String location = created.getResponse().getHeader("Location");
        assertNotNull(location);
        return location.substring(location.lastIndexOf('/') + 1);
    }

    private static String awaitDocument(String rosterId) throws InterruptedException {
        String[] body = new String[1];
        await(() -> {
            HttpResponse<String> response = es("GET", "/" + SearchIndex.INDEX + "/_doc/" + rosterId);
            body[0] = response.body();
            return response.statusCode() == 200;
        }, Duration.ofSeconds(60), "document " + rosterId + " indexed");
        return body[0];
    }

    /**
     * Waits until _search can see the document. GET _doc is realtime (translog) and returns 200
     * before the refresh that makes the document searchable, so awaitDocument is not enough here.
     */
    private static void awaitSearchable(String rosterId) throws InterruptedException {
        await(() -> compact(es("POST", "/" + SearchIndex.INDEX + "/_count",
                        "{\"query\":{\"term\":{\"rosterId\":\"" + rosterId + "\"}}}").body()).contains("\"count\":1"),
                Duration.ofSeconds(60), "document " + rosterId + " searchable");
    }

    private <T> T firstAssignment(String rosterId, String column, Class<T> type) {
        T value = jdbc.queryForObject("select " + column + " from assignment where roster_id = ? order by position limit 1",
                type, rosterId);
        assertNotNull(value);
        return value;
    }

    private static String compact(String json) {
        return json.replace(" ", "");
    }

    private static int version(String documentJson) {
        Matcher m = Pattern.compile("\"_version\"\\s*:\\s*(\\d+)").matcher(documentJson);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static String esUrl() {
        return "http://" + ELASTICSEARCH.getHost() + ":" + ELASTICSEARCH.getMappedPort(9200);
    }

    private static HttpResponse<String> es(String method, String path) {
        return es(method, path, null);
    }

    private static HttpResponse<String> es(String method, String path, String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(esUrl() + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        try {
            return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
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

    /** Tag of a Docker image row in VERSIONS.md (walks up from the working directory to the repo root). */
    static String versionsTag(String image) {
        Pattern row = Pattern.compile("^\\|\\s*`" + Pattern.quote(image) + "`[^|]*\\|\\s*([^|\\s]+)\\s*\\|");
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            Path versions = dir.resolve("VERSIONS.md");
            if (Files.isRegularFile(versions)) {
                try {
                    for (String line : Files.readAllLines(versions, StandardCharsets.UTF_8)) {
                        Matcher m = row.matcher(line);
                        if (m.find()) {
                            return m.group(1);
                        }
                    }
                } catch (IOException e) {
                    throw new IllegalStateException("cannot read " + versions, e);
                }
                throw new IllegalStateException("VERSIONS.md has no `" + image + "` (Docker image) row; "
                        + "resolve the tag and add it (QUESTIONS.md P13 X1)");
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("VERSIONS.md not found above " + Path.of("").toAbsolutePath());
    }
}
