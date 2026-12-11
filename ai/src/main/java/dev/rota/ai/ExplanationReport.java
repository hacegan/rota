package dev.rota.ai;

import java.util.List;

/** Structured output of POST /api/ai/explain; schema docs/contracts/ai/explanation-report.schema.json. */
public record ExplanationReport(String rosterId, String question, String summary, List<Finding> findings,
                                List<Citation> citations) {

    public ExplanationReport {
        findings = List.copyOf(findings);
        citations = List.copyOf(citations);
    }
}
