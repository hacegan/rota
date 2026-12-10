package dev.rota.bootstrap;

import com.jayway.jsonpath.JsonPath;
import dev.rota.application.RecallAtK;
import dev.rota.application.SearchKnowledge;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.Matchers.greaterThan;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P24 tests 1-3 (ADR 0012): the RAG knowledge base with a throwaway pgvector (Testcontainers, image from
 * VERSIONS.md), the real local ONNX embedding model (scripts/fetch-model.ps1 -> target/models/) and the real
 * fixtures/policies corpus. No external AI API, no key. Every test ingests first (ingest is idempotent).
 */
@SpringBootTest
@ActiveProfiles("rag")
class KnowledgeRagApiTest {

    /** VERSIONS.md "pgvector/pgvector (Docker image)"; same tag as platform/compose/vector.yml. */
    static final String PGVECTOR_IMAGE = "pgvector/pgvector:1.0.0-pg19";

    static final GenericContainer<?> PGVECTOR = new GenericContainer<>(DockerImageName.parse(PGVECTOR_IMAGE))
            .withEnv("POSTGRES_DB", "rota_vector")
            .withEnv("POSTGRES_USER", "rota")
            .withEnv("POSTGRES_PASSWORD", "rota-test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*", 2)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void pgvector(DynamicPropertyRegistry registry) {
        if (!PGVECTOR.isRunning()) {
            PGVECTOR.start();
        }
        registry.add("rota.knowledge.jdbc-url", KnowledgeRagApiTest::jdbcUrl);
        registry.add("rota.knowledge.username", () -> "rota");
        registry.add("rota.knowledge.password", () -> "rota-test-only");
    }

    private static String jdbcUrl() {
        return "jdbc:postgresql://" + PGVECTOR.getHost() + ":" + PGVECTOR.getMappedPort(5432) + "/rota_vector";
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private SearchKnowledge searchKnowledge;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        mockMvc.perform(post("/api/knowledge/ingest")).andExpect(status().isOk());
    }

    /** Test 1: after ingest, a search finds the relevant policy document first, with a score. */
    @Test
    void ingestThenSearchReturnsTheRelevantPolicy() throws Exception {
        String body = mockMvc.perform(get("/api/knowledge/search").param("q", "how much is overtime paid").param("k", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.k").value(5))
                .andExpect(jsonPath("$.results.length()").value(5))
                .andExpect(jsonPath("$.results[0].documentId").value("overtime"))
                .andExpect(jsonPath("$.results[0].title").value("Overtime policy"))
                .andExpect(jsonPath("$.results[0].score", greaterThan(0.0)))
                .andReturn().getResponse().getContentAsString();
        // JsonPath may hand back BigDecimal or Double depending on the JSON provider: compare as Number.
        List<Number> scores = JsonPath.read(body, "$.results[*].score");
        for (int i = 1; i < scores.size(); i++) {
            assertTrue(scores.get(i - 1).doubleValue() >= scores.get(i).doubleValue(), "scores not ranked: " + scores);
        }

        mockMvc.perform(get("/api/knowledge/search").param("q", " ").param("k", "5"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_parameter"));
        mockMvc.perform(get("/api/knowledge/search").param("q", "overtime").param("k", "21"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_parameter"));
    }

    /** Test 2: ingesting the same corpus again does not add vectors. */
    @Test
    void duplicateIngestDoesNotDuplicateVectors() throws Exception {
        long before = countRows();
        String result = mockMvc.perform(post("/api/knowledge/ingest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents", greaterThan(9)))
                .andReturn().getResponse().getContentAsString();
        int chunks = JsonPath.read(result, "$.chunks");

        assertEquals(chunks, before, "one row per chunk after the first ingest");
        assertEquals(before, countRows(), "second ingest must not add rows");
        assertEquals(before, countDistinctIds());
    }

    /** Test 3: recall@5 on fixtures/policies/eval.json, written to docs/eval/rag-recall.json; gate >= 0.8. */
    @Test
    void recallAtFiveMeetsTheGate() throws Exception {
        Path repoRoot = repoRoot();
        JsonMapper json = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        String eval = Files.readString(repoRoot.resolve("fixtures/policies/eval.json"), StandardCharsets.UTF_8);
        int k = JsonPath.<Integer>read(eval, "$.k");
        assertEquals(5, k, "the gate is recall@5");
        List<RecallAtK.Case> cases = new ArrayList<>();
        for (Map<String, Object> c : JsonPath.<List<Map<String, Object>>>read(eval, "$.cases")) {
            @SuppressWarnings("unchecked")
            Set<String> expected = new HashSet<>((List<String>) c.get("expected"));
            cases.add(new RecallAtK.Case((String) c.get("id"), (String) c.get("query"), expected));
        }

        RecallAtK.Report report = RecallAtK.evaluate(cases, k, searchKnowledge::rankedDocuments);

        Path out = repoRoot.resolve("docs/eval/rag-recall.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, json.writeValueAsString(report) + "\n", StandardCharsets.UTF_8);
        assertTrue(report.recall() >= RecallAtK.GATE,
                "recall@5 " + report.recall() + " < gate " + RecallAtK.GATE + " (see docs/eval/rag-recall.json)");
    }

    private static long countRows() throws Exception {
        return queryLong("select count(*) from public.rota_knowledge");
    }

    private static long countDistinctIds() throws Exception {
        return queryLong("select count(distinct id) from public.rota_knowledge");
    }

    private static long queryLong(String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(jdbcUrl(), "rota", "rota-test-only");
             Statement s = c.createStatement();
             ResultSet r = s.executeQuery(sql)) {
            r.next();
            return r.getLong(1);
        }
    }

    private static Path repoRoot() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve("fixtures/policies/eval.json"))) {
                return dir;
            }
        }
        throw new IllegalStateException("repository root (fixtures/policies/eval.json) not found");
    }
}
