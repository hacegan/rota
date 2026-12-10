package dev.rota.bootstrap;

import com.jayway.jsonpath.JsonPath;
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
import org.slf4j.LoggerFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.Slf4jLogConsumer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.services.s3.S3Client;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P23 tests 1-2: roster dossier export to S3 on a throwaway LocalStack (Testcontainers, image from
 * VERSIONS.md, SERVICES=s3), the real solver and fixtures, the default in-memory roster store. No real AWS:
 * the endpoint is the container's mapped port.
 */
@SpringBootTest
@ActiveProfiles("aws")
class AwsArtifactApiTest {

    /** VERSIONS.md "localstack/localstack (Docker image)"; same tag as platform/compose/localstack.yml. */
    static final String LOCALSTACK_IMAGE = "localstack/localstack:2026.11.2";

    static final GenericContainer<?> LOCALSTACK = new GenericContainer<>(DockerImageName.parse(LOCALSTACK_IMAGE))
            .withExposedPorts(4566)
            .withEnv("SERVICES", "s3")
            // Stream LocalStack's own output into the test log: a failed start removes the container, so
            // getLogs() afterwards is empty (CI run 48051889968).
            .withLogConsumer(new Slf4jLogConsumer(LoggerFactory.getLogger("localstack")).withPrefix("localstack"))
            // Ready = LocalStack's own "Ready." line (as `docker run` prints it on the local PC). The HTTP health
            // probe got only "Connection reset" in CI run 48051889968; the log line does not depend on the
            // port proxy. 5 minutes: the first start activates the license and loads the 2026.x plugins.
            .waitingFor(Wait.forLogMessage("(?s).*\\bReady\\.\\s*", 1).withStartupTimeout(Duration.ofMinutes(5)));

    static {
        // LocalStack 2026.x needs an account token (QUESTIONS.md P23 A1). It comes from the environment only:
        // locally $env:LOCALSTACK_AUTH_TOKEN, in CI the repository secret LOCALSTACK_AUTH_TOKEN. Never in a file.
        String token = System.getenv("LOCALSTACK_AUTH_TOKEN");
        boolean hasToken = token != null && !token.isBlank();
        if (hasToken) {
            LOCALSTACK.withEnv("LOCALSTACK_AUTH_TOKEN", token);
        }
        try {
            LOCALSTACK.start();
        } catch (RuntimeException e) {
            String logs;
            try {
                logs = LOCALSTACK.getLogs();
            } catch (RuntimeException ignored) {
                logs = "(no container logs)";
            }
            String tail = logs.length() > 2000 ? logs.substring(logs.length() - 2000) : logs;
            throw new IllegalStateException("LocalStack " + LOCALSTACK_IMAGE + " did not start"
                    + (hasToken ? "" : " and LOCALSTACK_AUTH_TOKEN is not set (QUESTIONS.md P23 A1)")
                    + ". Last container log lines:\n" + tail, e);
        }
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void localStack(DynamicPropertyRegistry registry) {
        registry.add("rota.aws.endpoint", () -> "http://" + LOCALSTACK.getHost() + ":" + LOCALSTACK.getMappedPort(4566));
        registry.add("rota.aws.bucket", () -> "rota-artifacts-test");
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private S3Client artifactS3Client;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    /** Test 1: the export writes one object; the presigned URL returns exactly those bytes. */
    @Test
    void exportWritesObjectAndPresignedDownloadReturnsSameBytes() throws Exception {
        String solved = mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String rosterId = JsonPath.read(solved, "$.id");

        String exported = mockMvc.perform(post("/api/rosters/{id}/export", rosterId))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", startsWith("/api/artifacts/")))
                .andExpect(jsonPath("$.rosterId").value(rosterId))
                .andExpect(jsonPath("$.key", startsWith("roster-dossiers/")))
                .andReturn().getResponse().getContentAsString();
        String artifactId = JsonPath.read(exported, "$.artifactId");
        String key = JsonPath.read(exported, "$.key");
        long sizeBytes = ((Number) JsonPath.read(exported, "$.sizeBytes")).longValue();

        byte[] stored = artifactS3Client.getObjectAsBytes(b -> b.bucket("rota-artifacts-test").key(key)).asByteArray();
        assertEquals(sizeBytes, stored.length);
        String dossier = new String(stored, java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(rosterId, JsonPath.read(dossier, "$.id"));
        assertEquals("mini", JsonPath.read(dossier, "$.fixture"));
        assertEquals(Boolean.TRUE, JsonPath.read(dossier, "$.score.feasible"));

        String download = mockMvc.perform(get("/api/artifacts/{id}/download", artifactId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.artifactId").value(artifactId))
                .andExpect(jsonPath("$.key").value(key))
                .andExpect(jsonPath("$.expiresInSeconds").value(900))
                .andReturn().getResponse().getContentAsString();
        String url = JsonPath.read(download, "$.url");

        HttpResponse<byte[]> fetched = HTTP.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, fetched.statusCode());
        assertArrayEquals(stored, fetched.body());
    }

    /** Test 2: unknown roster -> 404 roster_not_found; unknown or malformed artifact id -> 404. */
    @Test
    void missingRosterOrArtifactIsNotFound() throws Exception {
        mockMvc.perform(post("/api/rosters/{id}/export", "does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("roster_not_found"));
        mockMvc.perform(get("/api/artifacts/{id}/download", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("artifact_not_found"));
        mockMvc.perform(get("/api/artifacts/{id}/download", "not-an-artifact-id"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("artifact_not_found"));
    }
}
