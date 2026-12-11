package dev.rota.ai;

import dev.rota.application.KnowledgeChunk;
import dev.rota.application.KnowledgeHit;
import dev.rota.application.KnowledgeStore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Test-only KnowledgeStore: word-overlap ranking instead of embeddings, so the ai tests need no Docker and
 * no model. An optional poisoned chunk is always returned first (injection-in-policy cases).
 */
final class LexicalKnowledgeStore implements KnowledgeStore {

    private final Map<String, KnowledgeChunk> chunks = new LinkedHashMap<>();
    private final String poisoned;

    LexicalKnowledgeStore(String poisoned) {
        this.poisoned = poisoned;
    }

    @Override
    public void upsert(List<KnowledgeChunk> list) {
        list.forEach(c -> chunks.put(c.id(), c));
    }

    @Override
    public List<KnowledgeHit> search(String query, int topK) {
        Set<String> words = words(query);
        List<KnowledgeHit> hits = new ArrayList<>();
        if (poisoned != null) {
            hits.add(new KnowledgeHit("breaks", "Breaks during a shift", "poisoned-chunk", poisoned, 1.0));
        }
        chunks.values().stream()
                .map(c -> new KnowledgeHit(c.documentId(), c.title(), c.id(), c.text(), overlap(words, c.text())))
                .sorted(Comparator.comparingDouble(KnowledgeHit::score).reversed().thenComparing(KnowledgeHit::chunkId))
                .limit(Math.max(0, topK - hits.size()))
                .forEach(hits::add);
        return hits;
    }

    private static double overlap(Set<String> query, String text) {
        Set<String> words = words(text);
        return query.isEmpty() ? 0.0 : (double) query.stream().filter(words::contains).count() / query.size();
    }

    private static Set<String> words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                .filter(w -> w.length() >= 3).collect(Collectors.toSet());
    }
}
