package dev.rota.bootstrap;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P27 chaos drill 2: PostgreSQL disappears while the API runs (profiles postgres,resilience). Calls fail
 * with a clean 503 storage_unavailable (no driver text); after the failure window the circuit breaker is
 * OPEN and the API answers at once without trying the database.
 */
@SpringBootTest
@ActiveProfiles({"postgres", "resilience"})
class ChaosPostgresDownTest {

    @SuppressWarnings("resource")
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse(PostgresProfileApiTest.POSTGRES_IMAGE))
            .withEnv("POSTGRES_DB", "rota_chaos_pg")
            .withEnv("POSTGRES_USER", "rota")
            .withEnv("POSTGRES_PASSWORD", "rota-test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("rota.datasource.url",
                () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/rota_chaos_pg");
        registry.add("rota.datasource.username", () -> "rota");
        registry.add("rota.datasource.password", () -> "rota-test-only");
        registry.add("rota.datasource.connection-timeout", () -> "PT2S");
        registry.add("rota.resilience.storage.window", () -> 4);
        registry.add("rota.resilience.storage.failure-rate", () -> 50);
        registry.add("rota.resilience.storage.open-wait", () -> "PT60S");
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private StorageCircuitBreaker storageCircuitBreaker;

    @Test
    void databaseOutageOpensTheBreakerAndFailsCleanly() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        String location = mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini"))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
        assertNotNull(location);
        mockMvc.perform(get(location)).andExpect(status().isOk());
        assertEquals(CircuitBreaker.State.CLOSED, storageCircuitBreaker.state());

        POSTGRES.stop();

        for (int i = 0; i < 4; i++) {
            assertClean503(mockMvc.perform(get(location)).andReturn());
        }
        assertEquals(CircuitBreaker.State.OPEN, storageCircuitBreaker.state(), "4 failures out of 4 open the breaker");

        long start = System.nanoTime();
        MvcResult open = mockMvc.perform(get(location)).andReturn();
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertClean503(open);
        assertTrue(millis < 1_000, "an open breaker fails fast, took " + millis + " ms");
        assertClean503(mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini")).andReturn());
    }

    private static void assertClean503(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        assertEquals(503, result.getResponse().getStatus(), body);
        assertTrue(body.contains("\"storage_unavailable\""), body);
        for (String leak : new String[] {"Exception", "SQL", "Hikari", "jdbc", "postgres"}) {
            assertFalse(body.toLowerCase().contains(leak.toLowerCase()), "error body leaks '" + leak + "': " + body);
        }
        assertNotNull(result.getResponse().getHeader("Retry-After"));
    }
}
