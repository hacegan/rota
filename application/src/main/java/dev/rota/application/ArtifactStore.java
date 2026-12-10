package dev.rota.application;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;

/**
 * Object storage for exported artifacts (P23, ADR 0010). Implemented outside the application module
 * (aws module: S3 on LocalStack, profile {@code aws}). Implementations throw {@link ArtifactStoreException}
 * when the store cannot be reached; they never delete or overwrite anything else.
 */
public interface ArtifactStore {

    /** Stores {@code content} under {@code key}. */
    void put(String key, byte[] content, String contentType);

    /** A time-limited GET URL for {@code key}; empty if no object has that key. */
    Optional<URI> presignedGet(String key, Duration validity);
}
