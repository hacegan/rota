package dev.rota.application;

import java.util.Objects;

/**
 * One embedded piece of a policy document. The id is derived from (documentId, index) only, so ingesting the
 * same corpus again overwrites the same rows instead of adding new ones (P24 test 2).
 */
public record KnowledgeChunk(String id, String documentId, String title, int index, String text) {

    public KnowledgeChunk {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(documentId, "documentId");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(text, "text");
    }
}
