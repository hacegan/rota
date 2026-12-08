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

import java.net.ServerSocket;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P23 test 3: LocalStack down. The endpoint is a loopback port that was free a moment ago (nothing listens),
 * so every S3 call is refused. The API still starts (the bucket is created lazily), the export answers 503
 * artifact_store_unavailable with a fixed message, and the roster is still there (no data loss).
 */
@SpringBootTest(properties = "rota.aws.timeout=PT5S")
@ActiveProfiles("aws")
class AwsArtifactStoreDownTest {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @org.springframework.test.context.DynamicPropertySource
    static void deadEndpoint(org.springframework.test.context.DynamicPropertyRegistry registry) throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        int closed = port;
        registry.add("rota.aws.endpoint", () -> "http://127.0.0.1:" + closed);
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void exportFailsCleanlyAndTheRosterIsKept() throws Exception {
        String solved = mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String rosterId = JsonPath.read(solved, "$.id");

        mockMvc.perform(post("/api/rosters/{id}/export", rosterId))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("artifact_store_unavailable"))
                .andExpect(jsonPath("$.message", not(containsString("Exception"))))
                .andExpect(jsonPath("$.message", not(containsString("127.0.0.1"))));

        mockMvc.perform(get("/api/rosters/{id}", rosterId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(rosterId));

        mockMvc.perform(get("/api/artifacts/{id}/download", java.util.UUID.randomUUID().toString()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("artifact_store_unavailable"));
    }
}
