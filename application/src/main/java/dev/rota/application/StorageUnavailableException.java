package dev.rota.application;

/**
 * The roster store is unavailable, or its circuit breaker is open (P27, profile resilience). The message is
 * fixed and carries no driver text. REST: 503 storage_unavailable.
 */
public final class StorageUnavailableException extends RuntimeException {

    public StorageUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
