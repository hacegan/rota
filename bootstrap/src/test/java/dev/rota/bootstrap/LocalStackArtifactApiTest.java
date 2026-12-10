package dev.rota.bootstrap;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.LoggerFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.Slf4jLogConsumer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

/**
 * OPTIONAL (P24, ADR 0011): the same S3 tests against LocalStack. Runs only with ROTA_LOCALSTACK_TESTS=true
 * and a LOCALSTACK_AUTH_TOKEN in the environment (LocalStack 2026.x needs an account). Not part of the
 * default path and not run in CI; the default S3 test is {@link AwsArtifactApiTest} (MinIO).
 */
@EnabledIfEnvironmentVariable(named = "ROTA_LOCALSTACK_TESTS", matches = "true")
class LocalStackArtifactApiTest extends AbstractS3ArtifactApiTest {

    /** VERSIONS.md "localstack/localstack (Docker image)"; same tag as platform/compose/localstack.yml. */
    static final String LOCALSTACK_IMAGE = "localstack/localstack:2026.11.2";

    static final GenericContainer<?> LOCALSTACK = new GenericContainer<>(DockerImageName.parse(LOCALSTACK_IMAGE))
            .withExposedPorts(4566)
            .withEnv("SERVICES", "s3")
            .withLogConsumer(new Slf4jLogConsumer(LoggerFactory.getLogger("localstack")).withPrefix("localstack"))
            // LocalStack's own "Ready." line (P23: the HTTP probe was unreliable in CI).
            .waitingFor(Wait.forLogMessage("(?s).*\\bReady\\.\\s*", 1).withStartupTimeout(Duration.ofMinutes(5)));

    @DynamicPropertySource
    static void localStack(DynamicPropertyRegistry registry) {
        if (!LOCALSTACK.isRunning()) {
            String token = System.getenv("LOCALSTACK_AUTH_TOKEN");
            if (token != null && !token.isBlank()) {
                LOCALSTACK.withEnv("LOCALSTACK_AUTH_TOKEN", token);
            }
            LOCALSTACK.start();
        }
        registry.add("rota.aws.endpoint", () -> "http://" + LOCALSTACK.getHost() + ":" + LOCALSTACK.getMappedPort(4566));
        registry.add("rota.aws.access-key-id", () -> "test");
        registry.add("rota.aws.secret-access-key", () -> "test");
        registry.add("rota.aws.bucket", () -> BUCKET);
    }
}
