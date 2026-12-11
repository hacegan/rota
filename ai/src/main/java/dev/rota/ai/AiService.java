package dev.rota.ai;

import dev.rota.application.GetRoster;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

/**
 * Entry point of the AI layer (P25, ADR 0013): explain a roster, propose a rule, accept an MCP host's
 * explanation, serve read-only tools. Every decision is audited; every guardrail fails closed.
 * P26 (ADR 0014): every interaction is also recorded as an {@link AiTrace} (no text, only hashes, counts,
 * codes and timings) and handed to {@link AiTelemetry}; export failures never change the answer.
 */
public final class AiService {

    static final Pattern ROSTER_ID = Pattern.compile("[A-Za-z0-9._~-]{1,64}");
    static final int MAX_QUESTION_CHARS = 500;
    static final int MAX_RULE_CHARS = 1000;
    static final int MAX_REPORT_CHARS = 20_000;

    private static final System.Logger LOG = System.getLogger(AiService.class.getName());

    private final AiMode mode;
    private final String modelId;
    private final AgentLoop loop;
    private final GetRoster getRoster;
    private final Guardrails guardrails;
    private final ReadOnlyTools tools;
    private final AuditLog audit;
    private final AiTelemetry telemetry;
    private final Clock clock;

    AiService(AiMode mode, String modelId, AgentLoop loop, GetRoster getRoster, Guardrails guardrails, ReadOnlyTools tools,
              AuditLog audit, AiTelemetry telemetry, Clock clock) {
        this.mode = mode;
        this.modelId = modelId;
        this.loop = loop;
        this.getRoster = getRoster;
        this.guardrails = guardrails;
        this.tools = tools;
        this.audit = audit;
        this.telemetry = telemetry;
        this.clock = clock;
    }

    public AiMode mode() {
        return mode;
    }

    public ExplanationReport explain(String rosterId, String question) {
        return explain(rosterId, question, AiTrace.newId());
    }

    /** @param traceId 32 hex characters chosen by the caller (REST returns it as X-Rota-Trace-Id). */
    public ExplanationReport explain(String rosterId, String question, String traceId) {
        String id = rosterId(rosterId);
        String q = text(question, MAX_QUESTION_CHARS, "question");
        AiTrace trace = new AiTrace(traceId, "explain", mode.value(), modelId, id, clock);
        return audited(trace, "ACCEPTED", r -> r.citations().size(), () -> {
            String clean = requireSafeInput(q, trace);
            requireReasoning();
            getRoster.get(id);
            String raw = loop.explain(id, clean, trace);
            return checked(trace, () -> guardrails.validateExplanation(raw, id, clean));
        });
    }

    /** A proposal only: nothing is applied, no constraint or roster changes. */
    public ConstraintProposal proposeRule(String text) {
        return proposeRule(text, AiTrace.newId());
    }

    public ConstraintProposal proposeRule(String text, String traceId) {
        String t = text(text, MAX_RULE_CHARS, "text");
        AiTrace trace = new AiTrace(traceId, "propose_rule", mode.value(), modelId, "-", clock);
        return audited(trace, "PROPOSED_NOT_APPLIED", p -> p.citations().size(), () -> {
            String clean = requireSafeInput(t, trace);
            requireReasoning();
            String raw = loop.propose(clean, trace);
            return checked(trace, () -> guardrails.validateProposal(raw, clean));
        });
    }

    /** MCP host's answer (mcp-host mode): the same guardrails as a model answer. */
    public ExplanationReport submitExplanation(String rosterId, String question, String reportJson) {
        String id = rosterId(rosterId);
        String q = text(question, MAX_QUESTION_CHARS, "question");
        String report = text(reportJson, MAX_REPORT_CHARS, "reportJson");
        AiTrace trace = new AiTrace(AiTrace.newId(), "submission", mode.value(), "mcp-host", id, clock);
        return audited(trace, "ACCEPTED", r -> r.citations().size(), () -> {
            String clean = requireSafeInput(q, trace);
            getRoster.get(id);
            return checked(trace, () -> guardrails.validateExplanation(report, id, clean));
        });
    }

    /** MCP read-only tool call, audited and traced like everything else. */
    public String tool(String name, String subject, Supplier<String> call) {
        AiTrace trace = new AiTrace(AiTrace.newId(), "mcp_tool", mode.value(), "mcp-host", subject, clock);
        return audited(trace, "ALLOWED", r -> 0, () -> {
            Instant start = trace.now();
            String result = call.get();
            trace.tool(name, start);
            return result;
        });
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

    private String requireSafeInput(String text, AiTrace trace) {
        Instant start = trace.now();
        String clean = guardrails.redact(text);
        try {
            guardrails.checkInput(clean, "user input");
        } catch (GuardrailViolationException e) {
            trace.guardrail("input", start, "FAIL", e.reason().code());
            throw e;
        }
        trace.guardrail("input", start, "PASS", "ok");
        return clean;
    }

    private static <T> T checked(AiTrace trace, Supplier<T> validation) {
        Instant start = trace.now();
        try {
            T result = validation.get();
            trace.guardrail("output", start, "PASS", "ok");
            return result;
        } catch (GuardrailViolationException e) {
            trace.guardrail("output", start, "FAIL", e.reason().code());
            throw e;
        }
    }

    private void requireReasoning() {
        if (loop == null) {
            throw new AiModeException("rota.ai.mode=mcp-host: this app does not reason; an MCP host reads the tools and calls submitExplanation");
        }
    }

    private <T> T audited(AiTrace trace, String accepted, ToIntFunction<T> citations, Supplier<T> work) {
        String decision = "ERROR";
        String reason = "unexpected";
        int cited = 0;
        try {
            T result = work.get();
            decision = accepted;
            reason = "ok";
            cited = citations.applyAsInt(result);
            audit.append(trace.kind(), trace.subject(), decision, reason, details(trace));
            return result;
        } catch (GuardrailViolationException e) {
            decision = e.reason() == GuardrailViolationException.Reason.PROMPT_INJECTION ? "BLOCKED" : "REJECTED";
            reason = e.reason().code();
            audit.append(trace.kind(), trace.subject(), decision, reason, details(trace));
            throw e;
        } catch (AiModeException e) {
            decision = "REFUSED";
            reason = "mode";
            audit.append(trace.kind(), trace.subject(), decision, reason, details(trace));
            throw e;
        } catch (RuntimeException e) {
            reason = e.getClass().getSimpleName();
            audit.append(trace.kind(), trace.subject(), decision, reason, details(trace));
            throw e;
        } finally {
            trace.finish(decision, reason, cited);
            export(trace);
        }
    }

    private Map<String, String> details(AiTrace trace) {
        return Map.of("mode", mode.value(), "traceId", trace.id());
    }

    private void export(AiTrace trace) {
        try {
            telemetry.export(trace);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "AI telemetry export failed for trace " + trace.id() + ": " + e.getClass().getSimpleName());
        }
    }
}
