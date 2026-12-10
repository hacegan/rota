package dev.rota.application;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/**
 * Use case (P23): write a stored roster's dossier to the {@link ArtifactStore} under a new artifact id.
 * Read-only towards the roster store: if the artifact store fails, the roster is unchanged and the call
 * can simply be repeated ({@link ArtifactStoreException}).
 */
public final class ExportRoster {

    public static final String CONTENT_TYPE = "application/json";

    private final RosterRepository rosters;
    private final ArtifactStore artifacts;
    private final Function<Roster, byte[]> dossier;

    /** {@code dossier} renders a roster as the exported bytes (bootstrap: the REST Roster JSON). */
    public ExportRoster(RosterRepository rosters, ArtifactStore artifacts, Function<Roster, byte[]> dossier) {
        this.rosters = Objects.requireNonNull(rosters, "rosters");
        this.artifacts = Objects.requireNonNull(artifacts, "artifacts");
        this.dossier = Objects.requireNonNull(dossier, "dossier");
    }

    public RosterArtifact export(String rosterId) {
        if (rosterId == null) {
            throw new RosterNotFoundException("null");
        }
        Roster roster = rosters.findById(rosterId).orElseThrow(() -> new RosterNotFoundException(rosterId));
        byte[] content = dossier.apply(roster);
        String artifactId = UUID.randomUUID().toString();
        String key = RosterArtifact.keyFor(artifactId);
        artifacts.put(key, content, CONTENT_TYPE);
        return new RosterArtifact(artifactId, key, roster.id(), content.length);
    }
}
