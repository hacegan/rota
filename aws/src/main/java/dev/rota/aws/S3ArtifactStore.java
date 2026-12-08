package dev.rota.aws;

import dev.rota.application.ArtifactStore;
import dev.rota.application.ArtifactStoreException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link ArtifactStore} on S3 (LocalStack only, ADR 0010). One bucket; it is created on the first write
 * if missing, so the API starts even while LocalStack is down. Every SDK failure becomes an
 * {@link ArtifactStoreException}; nothing is deleted or overwritten (each export has a fresh key).
 */
public final class S3ArtifactStore implements ArtifactStore {

    private static final int NOT_FOUND = 404;

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;

    public S3ArtifactStore(S3Client s3, S3Presigner presigner, String bucket) {
        this.s3 = Objects.requireNonNull(s3, "s3");
        this.presigner = Objects.requireNonNull(presigner, "presigner");
        this.bucket = Objects.requireNonNull(bucket, "bucket");
    }

    @Override
    public void put(String key, byte[] content, String contentType) {
        try {
            try {
                write(key, content, contentType);
            } catch (NoSuchBucketException e) {
                s3.createBucket(b -> b.bucket(bucket));
                write(key, content, contentType);
            }
        } catch (SdkException e) {
            throw new ArtifactStoreException("artifact store unavailable (put " + key + ")", e);
        }
    }

    @Override
    public Optional<URI> presignedGet(String key, Duration validity) {
        try {
            s3.headObject(b -> b.bucket(bucket).key(key));
        } catch (S3Exception e) {
            if (e.statusCode() == NOT_FOUND) {
                return Optional.empty();
            }
            throw new ArtifactStoreException("artifact store unavailable (head " + key + ")", e);
        } catch (SdkException e) {
            throw new ArtifactStoreException("artifact store unavailable (head " + key + ")", e);
        }
        try {
            URI url = presigner.presignGetObject(p -> p.signatureDuration(validity)
                    .getObjectRequest(g -> g.bucket(bucket).key(key))).url().toURI();
            return Optional.of(url);
        } catch (SdkException | URISyntaxException e) {
            throw new ArtifactStoreException("artifact store unavailable (presign " + key + ")", e);
        }
    }

    private void write(String key, byte[] content, String contentType) {
        s3.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType).build(),
                RequestBody.fromBytes(content));
    }
}
