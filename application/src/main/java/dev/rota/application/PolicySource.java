package dev.rota.application;

import java.util.List;

/** Source of the policy documents to ingest (P24). Implemented in the knowledge module over fixtures/policies. */
public interface PolicySource {

    /** All documents, in a stable order. */
    List<PolicyDocument> documents();
}
