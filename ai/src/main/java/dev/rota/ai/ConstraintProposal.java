package dev.rota.ai;

import java.util.List;

/**
 * Structured output of POST /api/ai/propose-rule; schema docs/contracts/ai/constraint-proposal.schema.json.
 * Never applied: status is always PROPOSED and applied always false. Nothing in this module can change a
 * constraint (ArchUnit: no dependency on the solver).
 */
public record ConstraintProposal(String status, boolean applied, String requestText, String title, String level,
                                 List<String> relatedConstraints, String rationale, List<Citation> citations) {

    public static final String PROPOSED = "PROPOSED";

    public ConstraintProposal {
        relatedConstraints = List.copyOf(relatedConstraints);
        citations = List.copyOf(citations);
    }
}
