package dev.rota.application;

import java.util.List;

/**
 * Vector store port (P24). Implemented in the knowledge module (pgvector + local ONNX embeddings, profile rag);
 * application and domain never see Spring AI.
 */
public interface KnowledgeStore {

    /** Embeds and stores the chunks; a chunk whose id already exists is replaced, not duplicated. */
    void upsert(List<KnowledgeChunk> chunks);

    /** The {@code topK} chunks closest to {@code query}, best first. */
    List<KnowledgeHit> search(String query, int topK);
}
