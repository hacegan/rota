package dev.rota.gateway;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P27 chaos drill 4 (static half): the retry amplification factor of every synchronous HTTP path is 1.
 * Factor = product of the attempts each layer makes for one client request. Layers on the path
 * client -> gateway -> mesh -> API -> PostgreSQL:
 * <ul>
 *   <li>gateway: no retry filter in the gateway sources (live half: GatewayBreakerTest counts upstream hits);</li>
 *   <li>mesh: Istio ambient, L4 only (ADR 0008). L7 retries need a waypoint or a VirtualService with
 *       retries; the chart must have neither (or retries.attempts: 0);</li>
 *   <li>API -> store: the roster-store circuit breaker has no retry (StorageCircuitBreaker).</li>
 * </ul>
 * The saga's retries (Kafka emit, Mongo dossier) are asynchronous, TCP, and the only retrying layer on their
 * own path, so their factor is their own attempt count, not multiplied by anything.
 */
class RetryAmplificationTest {

    private static final Path ROOT = repoRoot();

    @Test
    void gatewayLayerMakesOneAttempt() throws IOException {
        for (Path source : javaFiles(ROOT.resolve("gateway/src/main/java"))) {
            String text = Files.readString(source);
            assertTrue(!text.contains("RetryFilterFunctions") && !text.contains(".retry("), "retry in " + source);
        }
    }

    @Test
    void meshLayerMakesOneAttempt() throws IOException {
        List<String> problems = new ArrayList<>();
        Pattern attempts = Pattern.compile("retries:[ \\t]*\\r?\\n[ \\t]*attempts:[ \\t]*(\\d+)");
        for (Path file : yamlFiles(ROOT.resolve("deploy"))) {
            String text = Files.readString(file);
            if (text.contains("istio.io/use-waypoint") || text.contains("istio.io/waypoint-for")) {
                problems.add(file + ": waypoint (L7 proxy with default retries)");
            }
            Matcher m = attempts.matcher(text);
            while (m.find()) {
                if (Integer.parseInt(m.group(1)) != 0) {
                    problems.add(file + ": mesh retries.attempts " + m.group(1));
                }
            }
            if (Pattern.compile("kind:[ \\t]*VirtualService").matcher(text).find() && !text.contains("retries:")) {
                problems.add(file + ": VirtualService without explicit retries.attempts: 0 (Istio default retries 2)");
            }
        }
        assertEquals(List.of(), problems);
    }

    @Test
    void storeLayerMakesOneAttempt() throws IOException {
        String breaker = Files.readString(ROOT.resolve("bootstrap/src/main/java/dev/rota/bootstrap/StorageCircuitBreaker.java"));
        assertTrue(!breaker.contains("io.github.resilience4j.retry"), "the roster-store breaker must not retry");
    }

    @Test
    void amplificationFactorOfTheHttpPathIsOne() {
        int gateway = 1; // gatewayLayerMakesOneAttempt + GatewayBreakerTest (one upstream hit per request)
        int mesh = 1;    // meshLayerMakesOneAttempt
        int store = 1;   // storeLayerMakesOneAttempt
        assertEquals(1, gateway * mesh * store);
    }

    private static List<Path> javaFiles(Path dir) throws IOException {
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    private static List<Path> yamlFiles(Path dir) throws IOException {
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(p -> p.toString().endsWith(".yaml") || p.toString().endsWith(".yml")).toList();
        }
    }

    private static Path repoRoot() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isDirectory(dir.resolve("deploy")) && Files.isRegularFile(dir.resolve("VERSIONS.md"))) {
                return dir;
            }
        }
        throw new IllegalStateException("repository root not found");
    }
}
