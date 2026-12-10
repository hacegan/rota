package dev.rota.bootstrap;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
 * P23 tests 1-2 against any local S3 (profile aws): the export writes one object, the presigned URL returns
 * exactly those bytes, missing roster/artifact -> 404. Subclasses start the S3 server and point
 * rota.aws.* at it: {@link AwsArtifactApiTest} (MinIO, the default, no token) and
 * {@link LocalStackArtifactApiTest} (optional, ROTA_LOCALSTACK_TESTS=true + token).
 */
@SpringBootTest
@ActiveProfiles("aws")
abstract class AbstractS3ArtifactApiTest {

    static final String BUCKET = "rota-artifacts-test";

    private static final HttpClient HTTP = HttpClient.newHttpClient();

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

        byte[] stored = artifactS3Client.getObjectAsBytes(b -> b.bucket(BUCKET).key(key)).asByteArray();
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
