package dev.rota.ai;

import dev.rota.application.GetRoster;

import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Entry point of the AI layer (P25, ADR 0013): explain a roster, propose a rule, accept an MCP host's
 * explanation, serve read-only tools. Every decision is audited; every guardrail fails closed.
 */
public final class AiService {

    static final Pattern ROSTER_ID = Pattern.compile("[A-Za-z0-9._~-]{1,64}");
    static final int MAX_QUESTION_CHARS = 500;
    static final int MAX_RULE_CHARS = 1000;
    static final int MAX_REPORT_CHARS = 20_000;

    private final AiMode mode;
    private final AgentLoop loop;
    private final GetRoster getRoster;
    private final Guardrails guardrails;
    private final ReadOnlyTools tools;
    private final AuditLog audit;

    AiService(AiMode mode, AgentLoop loop, GetRoster getRoster, Guardrails guardrails, ReadOnlyTools tools, AuditLog audit) {
        this.mode = mode;
        this.loop = loop;
        this.getRoster = getRoster;
        this.guardrails = guardrails;
        this.tools = tools;
        this.audit = audit;
    }

    public AiMode mode() {
        return mode;
    }

    public ExplanationReport explain(String rosterId, String question) {
        String id = rosterId(rosterId);
        String q = text(question, MAX_QUESTION_CHARS, "question");
        return audited("explain", id, "ACCEPTED", () -> {
            String clean = requireSafeInput(q);
            requireReasoning();
            getRoster.get(id);
            return guardrails.validateExplanation(loop.explain(id, clean), id, clean);
        });
    }

    /** A proposal only: nothing is applied, no constraint or roster changes. */
    public ConstraintProposal proposeRule(String text) {
        String t = text(text, MAX_RULE_CHARS, "text");
        return audited("propose_rule", "-", "PROPOSED_NOT_APPLIED", () -> {
            String clean = requireSafeInput(t);
            requireReasoning();
            return guardrails.validateProposal(loop.propose(clean), clean);
        });
    }

    /** MCP host's answer (mcp-host mode): the same guardrails as a model answer. */
    public ExplanationReport submitExplanation(String rosterId, String question, String reportJson) {
        String id = rosterId(rosterId);
        String q = text(question, MAX_QUESTION_CHARS, "question");
        String report = text(reportJson, MAX_REPORT_CHARS, "reportJson");
        return audited("submission", id, "ACCEPTED", () -> {
            String clean = requireSafeInput(q);
            getRoster.get(id);
            return guardrails.validateExplanation(report, id, clean);
        });
    }

    /** MCP read-only tool call, audited like everything else. */
    public String tool(String name, String subject, Supplier<String> call) {
        return audited("mcp_tool", subject, "ALLOWED", call);
    }

    public ReadOnlyTools tools() {
        return tools;
    }

    static String rosterId(String rosterId) {
        if (rosterId == null || !ROSTER_ID.matcher(rosterId).matches()) {
            throw new AiRequestException("rosterId must match [A-Za-z0-9._~-]{1,64}");
        }
        return rosterId;
    }

    private static String text(String value, int max, String name) {
        if (value == null || value.isBlank()) {
            throw new AiRequestException(name + " must not be blank");
        }
        String stripped = value.strip();
        if (stripped.length() > max) {
            throw new AiRequestException(name + " is longer than " + max + " characters");
        }
        if (stripped.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t')) {
            throw new AiRequestException(name + " contains control characters");
        }
        return stripped;
    }

    private String requireSafeInput(String text) {
        String clean = guardrails.redact(text);
        guardrails.checkInput(clean, "user input");
        return clean;
    }

    private void requireReasoning() {
        if (loop == null) {
            throw new AiModeException("rota.ai.mode=mcp-host: this app does not reason; an MCP host reads the tools and calls submitExplanation");
        }
    }

    private <T> T audited(String kind, String subject, String accepted, Supplier<T> work) {
        try {
            T result = work.get();
            audit.append(kind, subject, accepted, "ok", Map.of("mode", mode.value()));
            return result;
        } catch (GuardrailViolationException e) {
            String decision = e.reason() == GuardrailViolationException.Reason.PROMPT_INJECTION ? "BLOCKED" : "REJECTED";
            audit.append(kind, subject, decision, e.reason().code(), Map.of("mode", mode.value()));
            throw e;
        } catch (AiModeException e) {
            audit.append(kind, subject, "REFUSED", "mode", Map.of("mode", mode.value()));
            throw e;
        } catch (RuntimeException e) {
            audit.append(kind, subject, "ERROR", e.getClass().getSimpleName(), Map.of("mode", mode.value()));
            throw e;
        }
    }
}
