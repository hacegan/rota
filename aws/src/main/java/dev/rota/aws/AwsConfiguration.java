package dev.rota.aws;

import dev.rota.application.ArtifactStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;

/**
 * S3 artifact store (P23 ADR 0010, P24 ADR 0011), only under Spring profile {@code aws}. Never real AWS: the
 * endpoint is always overridden, path-style addressing is forced, and an endpoint on an AWS domain is refused
 * at startup. Default target: the local MinIO-compatible server (platform/compose/minio.yml, root credentials
 * from .env) - no account, no token. LocalStack only with the explicit profile {@code localstack}
 * (application-localstack.properties). Wired by hand like P10-P15.
 *
 * <p>Properties (application-aws.properties; defaults in brackets):
 * <ul>
 *   <li>{@code rota.aws.endpoint} [http://127.0.0.1:9000 = MinIO], {@code rota.aws.region} [us-east-1]</li>
 *   <li>{@code rota.aws.bucket} [rota-artifacts]</li>
 *   <li>{@code rota.aws.access-key-id} / {@code rota.aws.secret-access-key}: required (aws profile: MinIO root
 *       user from .env; localstack profile: LocalStack's test / test)</li>
 *   <li>{@code rota.aws.timeout} [PT10S]: per call, so a stopped S3 server fails fast</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Profile("aws")
public class AwsConfiguration {

    @Bean(destroyMethod = "close")
    S3Client artifactS3Client(@Value("${rota.aws.endpoint:http://127.0.0.1:9000}") String endpoint,
                              @Value("${rota.aws.region:us-east-1}") String region,
                              @Value("${rota.aws.access-key-id}") String accessKeyId,
                              @Value("${rota.aws.secret-access-key}") String secretAccessKey,
                              @Value("${rota.aws.timeout:PT10S}") String timeout) {
        Duration callTimeout = Duration.parse(timeout);
        return S3Client.builder()
                .endpointOverride(localEndpoint(endpoint))
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKeyId, secretAccessKey)))
                .forcePathStyle(true)
                .overrideConfiguration(c -> c.apiCallTimeout(callTimeout).apiCallAttemptTimeout(callTimeout))
                .build();
    }

    @Bean(destroyMethod = "close")
    S3Presigner artifactS3Presigner(@Value("${rota.aws.endpoint:http://127.0.0.1:9000}") String endpoint,
                                    @Value("${rota.aws.region:us-east-1}") String region,
                                    @Value("${rota.aws.access-key-id}") String accessKeyId,
                                    @Value("${rota.aws.secret-access-key}") String secretAccessKey) {
        return S3Presigner.builder()
                .endpointOverride(localEndpoint(endpoint))
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKeyId, secretAccessKey)))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    @Bean
    ArtifactStore s3ArtifactStore(S3Client artifactS3Client, S3Presigner artifactS3Presigner,
                                  @Value("${rota.aws.bucket:rota-artifacts}") String bucket) {
        return new S3ArtifactStore(artifactS3Client, artifactS3Presigner, bucket);
    }

    /** ADR 0010/0011: an explicit http(s) endpoint that is not an AWS domain; anything else stops the startup. */
    static URI localEndpoint(String endpoint) {
        URI uri;
        try {
            uri = URI.create(endpoint == null ? "" : endpoint.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("rota.aws.endpoint is not a URI: " + endpoint, e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("http") || scheme.equals("https")) || host.isEmpty()) {
            throw new IllegalStateException("rota.aws.endpoint must be an http(s) URL of the local S3 (MinIO or LocalStack), got '" + endpoint + "'");
        }
        if (host.equals("amazonaws.com") || host.endsWith(".amazonaws.com") || host.endsWith(".amazonaws.com.cn")
                || host.endsWith(".api.aws")) {
            throw new IllegalStateException("rota.aws.endpoint points at real AWS (" + host + "); local S3 only (ADR 0010, ADR 0011)");
        }
        return uri;
    }
}
