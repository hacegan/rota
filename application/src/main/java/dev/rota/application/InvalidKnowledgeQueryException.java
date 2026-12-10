package dev.rota.application;

/** A knowledge search with a blank or too long query, or a k outside the allowed range. */
public final class InvalidKnowledgeQueryException extends RuntimeException {

    public InvalidKnowledgeQueryException(String message) {
        super(message);
    }
}
