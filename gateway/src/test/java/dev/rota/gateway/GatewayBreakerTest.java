package dev.rota.gateway;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P27 gateway circuit breaker and chaos drill 4 at the edge: each client request is exactly one upstream
 * attempt (no retry, amplification factor 1); after the failure window the breaker opens and the gateway
 * answers 503 without calling the API at all.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("gateway")
class GatewayBreakerTest extends AbstractGatewayTest {

    @DynamicPropertySource
    static void breaker(DynamicPropertyRegistry registry) {
        gatewayProperties(registry);
        registry.add("rota.gateway.breaker.window", () -> 4);
        registry.add("rota.gateway.breaker.failure-rate", () -> 50);
        registry.add("rota.gateway.breaker.open-wait", () -> "PT60S");
        registry.add("rota.gateway.rate-limit.requests", () -> 1000);
    }

    @Autowired
    private CircuitBreaker apiCircuitBreaker;

    @Test
    void oneClientRequestIsOneUpstreamAttemptAndTheBreakerOpens() throws Exception {
        int start = API.hits("/api/fail");
        for (int i = 1; i <= 4; i++) {
            HttpResponse<String> response = get("/api/fail", Map.of("X-Client-Id", "breaker"));
            assertEquals(503, response.statusCode(), "the API's 503 is passed through");
            assertEquals(start + i, API.hits("/api/fail"), "retry amplification factor 1: exactly one upstream attempt per request");
        }
        assertEquals(CircuitBreaker.State.OPEN, apiCircuitBreaker.getState());

        long t0 = System.nanoTime();
        HttpResponse<String> open = get("/api/fail", Map.of("X-Client-Id", "breaker"));
        long millis = (System.nanoTime() - t0) / 1_000_000;

        assertEquals(503, open.statusCode());
        assertTrue(open.body().contains("upstream_circuit_open"), open.body());
        assertEquals(start + 4, API.hits("/api/fail"), "an open breaker does not call the API");
        assertTrue(millis < 1_000, "open breaker answers fast, took " + millis + " ms");
        assertTrue(open.headers().firstValue("Retry-After").isPresent());
    }
}
