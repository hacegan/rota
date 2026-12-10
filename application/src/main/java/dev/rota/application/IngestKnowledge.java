package dev.rota.application;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Use case (P24): read every policy document, chunk it and store the chunks in the {@link KnowledgeStore}.
 * Idempotent: chunk ids are derived from (document id, chunk index), so a second ingest of the same corpus
 * replaces the same rows (no duplicate vectors). The title is prepended to each chunk's text, so a chunk keeps
 * the topic of its document.
 */
public final class IngestKnowledge {

    private final PolicySource policies;
    private final KnowledgeStore store;
    private final int maxChars;

    public IngestKnowledge(PolicySource policies, KnowledgeStore store, int maxChars) {
        this.policies = Objects.requireNonNull(policies, "policies");
        this.store = Objects.requireNonNull(store, "store");
        this.maxChars = maxChars;
    }

    public IngestKnowledge(PolicySource policies, KnowledgeStore store) {
        this(policies, store, TextChunker.DEFAULT_MAX_CHARS);
    }

    public Result ingest() {
        List<PolicyDocument> documents = policies.documents();
        List<KnowledgeChunk> chunks = new ArrayList<>();
        for (PolicyDocument document : documents) {
            List<String> pieces = TextChunker.chunk(document.text(), maxChars);
            for (int i = 0; i < pieces.size(); i++) {
                chunks.add(new KnowledgeChunk(chunkId(document.id(), i), document.id(), document.title(), i,
                        document.title() + ". " + pieces.get(i)));
            }
        }
        store.upsert(chunks);
        return new Result(documents.size(), chunks.size());
    }

    /** Deterministic UUID (name-based) for a document's n-th chunk. */
    public static String chunkId(String documentId, int index) {
        return UUID.nameUUIDFromBytes(("rota-knowledge:" + documentId + "#" + index).getBytes(StandardCharsets.UTF_8)).toString();
    }

    public record Result(int documents, int chunks) {
    }
}
