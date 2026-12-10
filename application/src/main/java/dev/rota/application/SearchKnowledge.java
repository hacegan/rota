package dev.rota.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Use case (P24): semantic search over the knowledge base. {@link #search} returns the closest chunks (k 1..20);
 * {@link #rankedDocuments} returns the first k distinct documents in rank order (used by the recall@k eval).
 */
public final class SearchKnowledge {

    public static final int MAX_K = 20;
    public static final int MAX_QUERY_CHARS = 200;

    private final KnowledgeStore store;

    public SearchKnowledge(KnowledgeStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public List<KnowledgeHit> search(String query, int k) {
        validate(query, k);
        return store.search(query.strip(), k);
    }

    /** First {@code k} distinct document ids by rank (asks the store for more chunks, since one document has several). */
    public List<String> rankedDocuments(String query, int k) {
        validate(query, k);
        Set<String> documents = new LinkedHashSet<>();
        for (KnowledgeHit hit : store.search(query.strip(), Math.min(k * 4, 50))) {
            documents.add(hit.documentId());
            if (documents.size() == k) {
                break;
            }
        }
        return new ArrayList<>(documents);
    }

    private static void validate(String query, int k) {
        if (query == null || query.isBlank()) {
            throw new InvalidKnowledgeQueryException("query q must not be blank");
        }
        if (query.strip().length() > MAX_QUERY_CHARS) {
            throw new InvalidKnowledgeQueryException("query q is longer than " + MAX_QUERY_CHARS + " characters");
        }
        if (k < 1 || k > MAX_K) {
            throw new InvalidKnowledgeQueryException("k must be between 1 and " + MAX_K);
        }
    }
}
