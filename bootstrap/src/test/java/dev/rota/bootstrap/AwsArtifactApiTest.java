package dev.rota.bootstrap;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

/**
 * P23 tests 1-2 on the DEFAULT local S3 since P24 (ADR 0011): a throwaway MinIO-compatible server
 * (Testcontainers, image from VERSIONS.md, pgsty/silo fork). No account, no token, no LocalStack.
 * The container starts lazily when the Spring context asks for its properties.
 */
class AwsArtifactApiTest extends AbstractS3ArtifactApiTest {

    /** VERSIONS.md "pgsty/silo (Docker image, MinIO fork ...)"; same tag as platform/compose/minio.yml. */
    static final String MINIO_IMAGE = "pgsty/silo:RELEASE.2026-12-07T07-00-00Z";

    static final String ROOT_USER = "rota-test";
    static final String ROOT_PASSWORD = "rota-test-only-secret";

    static final GenericContainer<?> MINIO = new GenericContainer<>(DockerImageName.parse(MINIO_IMAGE))
            .withCommand("server", "/data")
            .withEnv("MINIO_ROOT_USER", ROOT_USER)
            .withEnv("MINIO_ROOT_PASSWORD", ROOT_PASSWORD)
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000).forStatusCode(200)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void minio(DynamicPropertyRegistry registry) {
        if (!MINIO.isRunning()) {
            MINIO.start();
        }
        registry.add("rota.aws.endpoint", () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        registry.add("rota.aws.access-key-id", () -> ROOT_USER);
        registry.add("rota.aws.secret-access-key", () -> ROOT_PASSWORD);
        registry.add("rota.aws.bucket", () -> BUCKET);
    }
}
