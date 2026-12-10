package dev.rota.knowledge;

import dev.rota.application.KnowledgeChunk;
import dev.rota.application.KnowledgeHit;
import dev.rota.application.KnowledgeStore;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link KnowledgeStore} on Spring AI's PgVectorStore (P24, ADR 0012). Chunk ids are the row ids, and
 * PgVectorStore writes with INSERT ... ON CONFLICT (id) DO UPDATE, so re-ingesting replaces rows instead of
 * duplicating them. Embeddings come from the local ONNX model (no external API).
 */
public final class PgVectorKnowledgeStore implements KnowledgeStore {

    static final String DOCUMENT_ID = "documentId";
    static final String TITLE = "title";
    static final String CHUNK = "chunk";

    private final VectorStore vectorStore;

    public PgVectorKnowledgeStore(VectorStore vectorStore) {
        this.vectorStore = Objects.requireNonNull(vectorStore, "vectorStore");
    }

    @Override
    public void upsert(List<KnowledgeChunk> chunks) {
        if (chunks.isEmpty()) {
            return;
        }
        vectorStore.add(chunks.stream()
                .map(c -> new Document(c.id(), c.text(), Map.of(DOCUMENT_ID, c.documentId(), TITLE, c.title(), CHUNK, c.index())))
                .toList());
    }

    @Override
    public List<KnowledgeHit> search(String query, int topK) {
        return vectorStore.similaritySearch(SearchRequest.builder().query(query).topK(topK).build()).stream()
                .map(d -> new KnowledgeHit(String.valueOf(d.getMetadata().get(DOCUMENT_ID)),
                        String.valueOf(d.getMetadata().get(TITLE)), d.getId(), d.getText(),
                        d.getScore() == null ? 0.0 : d.getScore()))
                .toList();
    }
}
