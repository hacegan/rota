package dev.rota.ai;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What happened in one AI interaction (P26), recorded for observability: timings, prompt hashes, steps, tool
 * calls, guardrail checks, the final decision and the citation count. It holds NO text: no question, no
 * prompt, no answer, no policy excerpt, no roster content (ADR 0014). One instance per request, used on the
 * request thread only.
 */
public final class AiTrace {

    /** Advisor-context key under which the agent loop hands the trace to the advisors. */
    public static final String CONTEXT_KEY = "rota.ai.trace";

    private static final Pattern ID = Pattern.compile("[0-9a-f]{32}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String id;
    private final String kind;
    private final String mode;
    private final String modelId;
    private final String subject;
    private final Clock clock;
    private final Instant start;
    private final List<Step> steps = new ArrayList<>();
    private final List<ToolCall> tools = new ArrayList<>();
    private final List<GuardrailCheck> guardrails = new ArrayList<>();
    private Instant end;
    private String decision = "ERROR";
    private String reason = "unfinished";
    private int citations;

    AiTrace(String id, String kind, String mode, String modelId, String subject, Clock clock) {
        if (id == null || !ID.matcher(id).matches() || id.chars().allMatch(c -> c == '0')) {
            throw new AiRequestException("trace id must be 32 lowercase hex characters, not all zero");
        }
        this.id = id;
        this.kind = kind;
        this.mode = mode;
        this.modelId = modelId;
        this.subject = subject;
        this.clock = clock;
        this.start = clock.instant();
    }

    /** A new W3C-compatible trace id: 16 random bytes as 32 lowercase hex characters. */
    public static String newId() {
        byte[] bytes = new byte[16];
        do {
            RANDOM.nextBytes(bytes);
        } while (allZero(bytes));
        return HexFormat.of().formatHex(bytes);
    }

    Instant now() {
        return clock.instant();
    }

    void step(String promptHash, Instant stepStart, String outcome) {
        steps.add(new Step(steps.size() + 1, promptHash, stepStart, now(), outcome));
    }

    void tool(String name, Instant toolStart) {
        tools.add(new ToolCall(steps.size(), name, toolStart, now()));
    }

    void guardrail(String stage, Instant checkStart, String result, String code) {
        guardrails.add(new GuardrailCheck(stage, checkStart, now(), result, code));
    }

    void finish(String finalDecision, String finalReason, int citationCount) {
        this.end = now();
        this.decision = finalDecision;
        this.reason = finalReason;
        this.citations = citationCount;
    }

    public String id() {
        return id;
    }

    public String kind() {
        return kind;
    }

    public String mode() {
        return mode;
    }

    public String modelId() {
        return modelId;
    }

    public String subject() {
        return subject;
    }

    public Instant start() {
        return start;
    }

    public Instant end() {
        return end == null ? now() : end;
    }

    public long latencyMillis() {
        return Duration.between(start, end()).toMillis();
    }

    public String decision() {
        return decision;
    }

    public String reason() {
        return reason;
    }

    public int citations() {
        return citations;
    }

    public List<Step> steps() {
        return List.copyOf(steps);
    }

    public List<ToolCall> tools() {
        return List.copyOf(tools);
    }

    public List<GuardrailCheck> guardrails() {
        return List.copyOf(guardrails);
    }

    /** Last prompt hash sent to the model, or "" when the request never reached it. */
    public String lastPromptHash() {
        return steps.isEmpty() ? "" : steps.get(steps.size() - 1).promptHash();
    }

    private static boolean allZero(byte[] bytes) {
        for (byte b : bytes) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    /** One model call: number, cassette key, timing, outcome (ALLOWED, BLOCKED, ERROR). */
    public record Step(int number, String promptHash, Instant start, Instant end, String outcome) {
    }

    /** One read-only tool call after model step {@code step}. */
    public record ToolCall(int step, String tool, Instant start, Instant end) {
    }

    /** One guardrail evaluation: stage input | output, result PASS | FAIL, rule code. */
    public record GuardrailCheck(String stage, Instant start, Instant end, String result, String code) {
    }
}
