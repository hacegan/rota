package dev.rota.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P27 gateway: routing, correlation id, security headers, size limit, Redis rate limit, loopback. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("gateway")
class GatewayRouteTest extends AbstractGatewayTest {

    @DynamicPropertySource
    static void limits(DynamicPropertyRegistry registry) {
        gatewayProperties(registry);
        registry.add("rota.gateway.rate-limit.requests", () -> 15);
        registry.add("rota.gateway.rate-limit.window", () -> "PT60S");
    }

    @Autowired
    private Environment environment;

    @Test
    void routesApiAndPropagatesTheCorrelationId() throws Exception {
        HttpResponse<String> response = get("/api/health", Map.of("X-Correlation-Id", "corr-gw-000001", "X-Client-Id", client()));

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("\"UP\""), response.body());
        assertEquals("corr-gw-000001", response.headers().firstValue("X-Correlation-Id").orElse(""));
        assertEquals("corr-gw-000001", API.lastCorrelationId.get("/api/health"), "forwarded to the API");
    }

    @Test
    void invalidOrMissingCorrelationIdIsReplaced() throws Exception {
        HttpResponse<String> response = get("/api/health", Map.of("X-Correlation-Id", "bad", "X-Client-Id", client()));

        String id = response.headers().firstValue("X-Correlation-Id").orElse("");
        assertNotEquals("bad", id);
        UUID.fromString(id);
        assertEquals(id, API.lastCorrelationId.get("/api/health"));
    }

    @Test
    void securityHeadersOnEveryResponse() throws Exception {
        for (HttpResponse<String> response : List.of(
                get("/api/health", Map.of("X-Client-Id", client())),
                get("/not-routed", Map.of("X-Client-Id", client())),
                post("/api/echo", HttpRequest.BodyPublishers.ofByteArray(new byte[70_000]), Map.of("X-Client-Id", client())))) {
            assertEquals("nosniff", response.headers().firstValue("X-Content-Type-Options").orElse(""), "status " + response.statusCode());
            assertEquals("DENY", response.headers().firstValue("X-Frame-Options").orElse(""));
            assertTrue(response.headers().firstValue("Content-Security-Policy").orElse("").contains("default-src 'none'"));
            assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(""));
        }
    }

    @Test
    void oversizeAndUndeclaredBodiesNeverReachTheApi() throws Exception {
        int before = API.hits("/api/echo");

        HttpResponse<String> tooBig = post("/api/echo", HttpRequest.BodyPublishers.ofByteArray(new byte[70_000]), Map.of("X-Client-Id", client()));
        HttpResponse<String> chunked = post("/api/echo",
                HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[100])), Map.of("X-Client-Id", client()));
        HttpResponse<String> fine = post("/api/echo", HttpRequest.BodyPublishers.ofString("{}"), Map.of("X-Client-Id", client()));

        assertEquals(413, tooBig.statusCode());
        assertTrue(tooBig.body().contains("payload_too_large"));
        assertEquals(411, chunked.statusCode());
        assertEquals(200, fine.statusCode());
        assertEquals(before + 1, API.hits("/api/echo"), "only the small, declared body was forwarded");
    }

    @Test
    void rateLimitPerClientIsKeptInRedis() throws Exception {
        String client = client();
        int ok = 0;
        int limited = 0;
        String retryAfter = "";
        for (int i = 0; i < 20; i++) {
            HttpResponse<String> response = get("/api/health", Map.of("X-Client-Id", client));
            if (response.statusCode() == 200) {
                ok++;
            } else if (response.statusCode() == 429) {
                limited++;
                retryAfter = response.headers().firstValue("Retry-After").orElse("");
                assertTrue(response.body().contains("rate_limited"));
            }
        }
        assertEquals(15, ok);
        assertEquals(5, limited);
        assertTrue(Integer.parseInt(retryAfter) >= 1);
        var keys = REDIS.execInContainer("redis-cli", "--scan", "--pattern", "rota:gw:rl:id:" + client + ":*");
        assertTrue(keys.getStdout().contains(client), "counter lives in Redis: " + keys.getStdout());
        assertEquals(200, get("/api/health", Map.of("X-Client-Id", client())).statusCode(), "other clients are not affected");
    }

    @Test
    void onlyApiPathsAreRoutedAndTheGatewayListensOnLoopback() throws Exception {
        assertEquals(404, get("/actuator/health", Map.of("X-Client-Id", client())).statusCode());
        assertEquals("127.0.0.1", environment.getProperty("server.address"));
    }

    private static String client() {
        return "t-" + UUID.randomUUID().toString().substring(0, 12);
    }
}
