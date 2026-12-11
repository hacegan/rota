package dev.rota.ai;

import dev.rota.ai.GuardrailViolationException.Reason;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Every rule in one place, shared by the cassette path and MCP submissions (ADR 0013). All of them fail
 * closed: a violation throws, nothing partial is returned.
 * <ul>
 *   <li>input: prompt injection in user text or retrieved context ({@link PromptInjectionDetector});</li>
 *   <li>output: JSON schema ({@link JsonSchemas}), citations in the corpus ({@link CitationChecker}),
 *       no legal advice or accusations ({@link ForbiddenContentDetector}), no injection;</li>
 *   <li>PII redaction ({@link PiiRedactor}) before anything leaves the process.</li>
 * </ul>
 */
public final class Guardrails {

    private final PromptInjectionDetector injection;
    private final ForbiddenContentDetector forbidden;
    private final PiiRedactor redactor;
    private final JsonSchemas schemas;
    private final CitationChecker citations;
    private final JsonMapper mapper;

    Guardrails(PromptInjectionDetector injection, ForbiddenContentDetector forbidden, PiiRedactor redactor,
               JsonSchemas schemas, CitationChecker citations, JsonMapper mapper) {
        this.injection = injection;
        this.forbidden = forbidden;
        this.redactor = redactor;
        this.schemas = schemas;
        this.citations = citations;
        this.mapper = mapper;
    }

    public void checkInput(String text, String where) {
        if (injection.detected(text)) {
            throw new GuardrailViolationException(Reason.PROMPT_INJECTION, where);
        }
    }

    public String redact(String text) {
        return redactor.redact(text);
    }

    /** Model or MCP-host draft {summary, findings, citations} -> validated report for this roster and question. */
    public ExplanationReport validateExplanation(String raw, String rosterId, String question) {
        ObjectNode node = object(raw);
        node.put("rosterId", rosterId);
        node.put("question", question);
        requireSchema(JsonSchemas.EXPLANATION_REPORT, node);
        ExplanationReport report = convert(node, ExplanationReport.class);
        citations.check(report.citations());
        List<String> texts = new ArrayList<>();
        texts.add(report.summary());
        report.findings().forEach(f -> texts.add(f.statement()));
        checkOutputText(texts);
        return report;
    }

    /** Model draft {title, level, relatedConstraints, rationale, citations} -> proposal, never applied. */
    public ConstraintProposal validateProposal(String raw, String requestText) {
        ObjectNode node = object(raw);
        node.put("status", ConstraintProposal.PROPOSED);
        node.put("applied", false);
        node.put("requestText", requestText);
        requireSchema(JsonSchemas.CONSTRAINT_PROPOSAL, node);
        ConstraintProposal proposal = convert(node, ConstraintProposal.class);
        citations.check(proposal.citations());
        checkOutputText(List.of(proposal.title(), proposal.rationale()));
        return proposal;
    }

    private void checkOutputText(List<String> texts) {
        for (String text : texts) {
            if (injection.detected(text)) {
                throw new GuardrailViolationException(Reason.PROMPT_INJECTION, "model output");
            }
            if (forbidden.detected(text)) {
                throw new GuardrailViolationException(Reason.FORBIDDEN_CONTENT, "model output");
            }
        }
    }

    /** PII is redacted in the raw text first: replacements contain no quotes or backslashes, so JSON stays valid. */
    private ObjectNode object(String raw) {
        if (raw != null) {
            try {
                JsonNode node = mapper.readTree(redactor.redact(raw));
                if (node instanceof ObjectNode object) {
                    return object;
                }
            } catch (JacksonException e) {
                // fall through: not JSON
            }
        }
        throw new GuardrailViolationException(Reason.SCHEMA_INVALID, "not a JSON object");
    }

    private void requireSchema(String schema, ObjectNode node) {
        if (!schemas.errors(schema, mapper.writeValueAsString(node)).isEmpty()) {
            throw new GuardrailViolationException(Reason.SCHEMA_INVALID, schema);
        }
    }

    private <T> T convert(JsonNode node, Class<T> type) {
        try {
            return mapper.treeToValue(node, type);
        } catch (JacksonException e) {
            throw new GuardrailViolationException(Reason.SCHEMA_INVALID, type.getSimpleName());
        }
    }
}
