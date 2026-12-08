package dev.rota.application;

import java.util.Objects;

/** An exported roster dossier: its artifact id, its object key, the roster it came from and its size. */
public record RosterArtifact(String artifactId, String key, String rosterId, long sizeBytes) {

    /** Object key prefix of roster dossiers. */
    public static final String KEY_PREFIX = "roster-dossiers/";

    public RosterArtifact {
        Objects.requireNonNull(artifactId, "artifactId");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(rosterId, "rosterId");
    }

    /** The object key of an artifact id; the id is the only variable part, so keys cannot be steered. */
    public static String keyFor(String artifactId) {
        return KEY_PREFIX + artifactId + ".json";
    }
}
