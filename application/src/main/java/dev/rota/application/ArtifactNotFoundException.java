package dev.rota.application;

/** No artifact has the requested id (or the id is not an artifact id at all). */
public final class ArtifactNotFoundException extends RuntimeException {

    public ArtifactNotFoundException(String id) {
        super("artifact not found: " + id);
    }
}
