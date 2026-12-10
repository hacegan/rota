package dev.rota.application;

/** The artifact store could not be reached or refused the call. Nothing was changed in the roster store. */
public final class ArtifactStoreException extends RuntimeException {

    public ArtifactStoreException(String message, Throwable cause) {
        super(message, cause);
    }
}
