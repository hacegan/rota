package dev.rota.application;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P24 knowledge use cases against in-memory fakes (no pgvector, no model, no Spring AI). */
class KnowledgeUseCasesTest {

    private static final List<PolicyDocument> DOCS = List.of(
            new PolicyDocument("overtime", "Overtime policy", "Overtime is paid at 150 percent.\n\nApproval is needed."),
            new PolicyDocument("breaks", "Breaks during a shift", "A 30 minute break after six hours."));

    /** Map keyed by chunk id, like the pgvector table's primary key. */
    private static final class FakeStore implements KnowledgeStore {
        final Map<String, KnowledgeChunk> rows = new LinkedHashMap<>();
        List<KnowledgeHit> nextHits = List.of();

        @Override
        public void upsert(List<KnowledgeChunk> chunks) {
            chunks.forEach(c -> rows.put(c.id(), c));
        }

        @Override
        public List<KnowledgeHit> search(String query, int topK) {
            return nextHits.subList(0, Math.min(topK, nextHits.size()));
        }
    }

    @Test
    void chunkerKeepsParagraphsAndRespectsTheLimit() {
        String text = "First paragraph here.\n\nSecond paragraph,\nwrapped.\r\n\r\n" + "word ".repeat(80);
        List<String> chunks = TextChunker.chunk(text, 120);
        assertTrue(chunks.size() >= 3);
        assertTrue(chunks.stream().allMatch(c -> c.length() <= 120), chunks.toString());
        assertEquals("First paragraph here. Second paragraph, wrapped.", chunks.get(0));
        assertEquals(chunks, TextChunker.chunk(text, 120));
        assertThrows(IllegalArgumentException.class, () -> TextChunker.chunk(text, 10));
    }

    @Test
    void ingestTwiceKeepsTheSameRows() {
        FakeStore store = new FakeStore();
        IngestKnowledge ingest = new IngestKnowledge(() -> DOCS, store);

        IngestKnowledge.Result first = ingest.ingest();
        int rowsAfterFirst = store.rows.size();
        IngestKnowledge.Result second = ingest.ingest();

        assertEquals(2, first.documents());
        assertEquals(first, second);
        assertEquals(first.chunks(), rowsAfterFirst);
        assertEquals(rowsAfterFirst, store.rows.size());
        assertEquals(IngestKnowledge.chunkId("overtime", 0), IngestKnowledge.chunkId("overtime", 0));
        assertFalse(IngestKnowledge.chunkId("overtime", 0).equals(IngestKnowledge.chunkId("overtime", 1)));
        assertTrue(store.rows.values().stream().allMatch(c -> c.text().startsWith(c.title() + ". ")));
    }

    @Test
    void searchValidatesQueryAndK() {
        SearchKnowledge search = new SearchKnowledge(new FakeStore());
        assertThrows(InvalidKnowledgeQueryException.class, () -> search.search(" ", 5));
        assertThrows(InvalidKnowledgeQueryException.class, () -> search.search(null, 5));
        assertThrows(InvalidKnowledgeQueryException.class, () -> search.search("x".repeat(201), 5));
        assertThrows(InvalidKnowledgeQueryException.class, () -> search.search("overtime", 0));
        assertThrows(InvalidKnowledgeQueryException.class, () -> search.search("overtime", 21));
        assertEquals(List.of(), search.search("overtime", 20));
    }

    @Test
    void rankedDocumentsAreDistinctAndInRankOrder() {
        FakeStore store = new FakeStore();
        store.nextHits = List.of(hit("a", 0.9), hit("a", 0.8), hit("b", 0.7), hit("c", 0.6), hit("b", 0.5));
        assertEquals(List.of("a", "b"), new SearchKnowledge(store).rankedDocuments("q", 2));
        assertEquals(List.of("a", "b", "c"), new SearchKnowledge(store).rankedDocuments("q", 5));
    }

    @Test
    void recallAtKAveragesPerQueryRecall() {
        List<RecallAtK.Case> cases = List.of(
                new RecallAtK.Case("q1", "one", Set.of("a")),
                new RecallAtK.Case("q2", "two", Set.of("b", "z")),
                new RecallAtK.Case("q3", "three", Set.of("c")));
        Map<String, List<String>> ranking = Map.of("one", List.of("a", "x"), "two", List.of("b"), "three", List.of("x", "y"));
        List<String> asked = new ArrayList<>();
        RecallAtK.Report report = RecallAtK.evaluate(cases, 5, (q, k) -> {
            asked.add(q + "@" + k);
            return ranking.get(q);
        });
        assertEquals(0.5, report.recall());
        assertFalse(report.passed());
        assertEquals(0.8, report.gate());
        assertEquals(List.of("one@5", "two@5", "three@5"), asked);
        assertEquals(List.of("b"), report.cases().get(1).found());
        assertThrows(IllegalArgumentException.class, () -> new RecallAtK.Case("q", "x", Set.of()));
    }

    private static KnowledgeHit hit(String doc, double score) {
        return new KnowledgeHit(doc, doc, doc + score, "text", score);
    }
}
