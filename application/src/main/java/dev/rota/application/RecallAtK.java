package dev.rota.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Retrieval eval (P24, ADR 0012): recall@k = mean over the labelled queries of
 * |expected documents among the first k ranked documents| / |expected documents|.
 * {@link #GATE} is the release gate and is fixed here on purpose: it is not read from the eval data.
 */
public final class RecallAtK {

    /** recall@5 must be at least this. Do not lower it to make a run pass (ADR 0012). */
    public static final double GATE = 0.8;

    private RecallAtK() {
    }

    public static Report evaluate(List<Case> cases, int k, BiFunction<String, Integer, List<String>> rankedDocuments) {
        if (cases.isEmpty()) {
            throw new IllegalArgumentException("no eval cases");
        }
        List<CaseResult> results = new ArrayList<>();
        double sum = 0;
        for (Case c : cases) {
            List<String> ranked = rankedDocuments.apply(c.query(), k);
            List<String> top = ranked.subList(0, Math.min(k, ranked.size()));
            List<String> found = c.expected().stream().filter(top::contains).sorted().toList();
            double recall = (double) found.size() / c.expected().size();
            sum += recall;
            results.add(new CaseResult(c.id(), c.query(), c.expected().stream().sorted().toList(), List.copyOf(top), found, recall));
        }
        double recall = sum / cases.size();
        return new Report(k, GATE, round(recall), recall >= GATE, cases.size(), results);
    }

    private static double round(double value) {
        return Math.round(value * 10_000d) / 10_000d;
    }

    public record Case(String id, String query, Set<String> expected) {

        public Case {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(query, "query");
            expected = Set.copyOf(expected);
            if (expected.isEmpty()) {
                throw new IllegalArgumentException("case " + id + " has no expected documents");
            }
        }
    }

    public record CaseResult(String id, String query, List<String> expected, List<String> top, List<String> found,
                             double recall) {
    }

    /** {@code passed} = recall >= gate. Written to docs/eval/rag-recall.json by the gate test. */
    public record Report(int k, double gate, double recall, boolean passed, int queries, List<CaseResult> cases) {
    }
}
