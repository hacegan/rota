package dev.rota.ai;

import dev.rota.application.PolicyDocument;
import dev.rota.application.PolicySource;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A citation exists only if its documentId is a document of the policy corpus (fixtures/policies) and its
 * quote appears in that document (case, quotes and whitespace normalized). A fabricated document or a
 * reworded quote is rejected (ADR 0013).
 */
public final class CitationChecker {

    private final PolicySource policies;
    private Map<String, String> corpus;

    public CitationChecker(PolicySource policies) {
        this.policies = policies;
    }

    public void check(List<Citation> citations) {
        for (int i = 0; i < citations.size(); i++) {
            if (!exists(citations.get(i))) {
                throw new GuardrailViolationException(GuardrailViolationException.Reason.CITATION_NOT_FOUND, "citation " + i);
            }
        }
    }

    public boolean exists(Citation citation) {
        if (citation == null || citation.documentId() == null || citation.quote() == null) {
            return false;
        }
        String document = corpus().get(citation.documentId());
        String quote = normalize(citation.quote());
        return document != null && quote.length() >= 8 && document.contains(quote);
    }

    private synchronized Map<String, String> corpus() {
        if (corpus == null) {
            Map<String, String> texts = new HashMap<>();
            for (PolicyDocument doc : policies.documents()) {
                texts.put(doc.id(), normalize(doc.title() + "\n" + doc.text()));
            }
            corpus = Map.copyOf(texts);
        }
        return corpus;
    }

    static String normalize(String text) {
        return text.replace('“', '"').replace('”', '"').replace('‘', '\'').replace('’', '\'')
                .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
    }
}
