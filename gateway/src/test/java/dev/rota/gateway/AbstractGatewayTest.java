package dev.rota.gateway;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared fixture of the gateway tests: a real Redis (Testcontainers, the VERSIONS.md image) for the rate
 * limit, and a stub API on 127.0.0.1 that records what the gateway forwarded.
 */
abstract class AbstractGatewayTest {

    /** VERSIONS.md "redis (Docker image)", as platform/compose/redis.yml. */
    static final String REDIS_IMAGE = "redis:8.12.0";

    @SuppressWarnings("resource")
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse(REDIS_IMAGE))
            .withExposedPorts(6379)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    static final StubApi API = new StubApi();

    static {
        REDIS.start();
    }

    /** Every subclass calls this from its own @DynamicPropertySource. */
    static void gatewayProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("rota.gateway.api-uri", () -> "http://127.0.0.1:" + API.port());
    }

    @Value("${local.server.port}")
    int port;

    final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();

    HttpResponse<String> get(String path, Map<String, String> headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
        headers.forEach(request::header);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> post(String path, HttpRequest.BodyPublisher body, Map<String, String> headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).POST(body);
        headers.forEach(request::header);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Stub of the Rota API: /api/health 200, /api/echo 200, /api/fail 503; counts hits and records headers. */
    static final class StubApi {

        final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();
        final Map<String, String> lastCorrelationId = new ConcurrentHashMap<>();
        private final HttpServer server;

        StubApi() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            server.createContext("/api/health", exchange -> reply(exchange, 200, "{\"status\":\"UP\"}"));
            server.createContext("/api/echo", exchange -> reply(exchange, 200, "{\"echo\":true}"));
            server.createContext("/api/fail", exchange -> reply(exchange, 503, "{\"error\":\"down\"}"));
            server.start();
        }

        int port() {
            return server.getAddress().getPort();
        }

        int hits(String path) {
            return hits.computeIfAbsent(path, p -> new AtomicInteger()).get();
        }

        private void reply(HttpExchange exchange, int status, String body) throws IOException {
            String path = exchange.getRequestURI().getPath();
            hits.computeIfAbsent(path, p -> new AtomicInteger()).incrementAndGet();
            String correlationId = exchange.getRequestHeaders().getFirst("X-Correlation-Id");
            if (correlationId != null) {
                lastCorrelationId.put(path, correlationId);
            }
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }
    }
}
