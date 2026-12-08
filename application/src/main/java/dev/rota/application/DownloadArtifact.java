package dev.rota.application;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Use case (P23): a time-limited download URL for an exported artifact. Only ids of the form
 * {@link ExportRoster} creates (lower-case UUIDs) are looked up; anything else is "not found", so a
 * caller cannot reach other keys of the bucket.
 */
public final class DownloadArtifact {

    private static final Pattern ARTIFACT_ID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final ArtifactStore artifacts;
    private final Duration validity;

    public DownloadArtifact(ArtifactStore artifacts, Duration validity) {
        this.artifacts = Objects.requireNonNull(artifacts, "artifacts");
        this.validity = Objects.requireNonNull(validity, "validity");
        if (validity.isNegative() || validity.isZero()) {
            throw new IllegalArgumentException("validity must be positive: " + validity);
        }
    }

    public Download download(String artifactId) {
        if (artifactId == null || !ARTIFACT_ID.matcher(artifactId).matches()) {
            throw new ArtifactNotFoundException(String.valueOf(artifactId));
        }
        String key = RosterArtifact.keyFor(artifactId);
        URI url = artifacts.presignedGet(key, validity).orElseThrow(() -> new ArtifactNotFoundException(artifactId));
        return new Download(artifactId, key, url.toString(), validity.toSeconds());
    }

    /** A presigned GET URL, valid for {@code expiresInSeconds} from now. */
    public record Download(String artifactId, String key, String url, long expiresInSeconds) {
    }
}
