package dev.rota.application;

/** A search result: the matching chunk, its document and the similarity score (higher = closer, 0..1). */
public record KnowledgeHit(String documentId, String title, String chunkId, String text, double score) {
}
