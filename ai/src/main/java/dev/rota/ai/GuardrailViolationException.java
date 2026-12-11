package dev.rota.ai;

/**
 * A guardrail refused a request or an answer (fail closed, ADR 0013). The message names the rule and where it
 * fired, never the offending text.
 */
public final class GuardrailViolationException extends RuntimeException {

    public enum Reason {
        PROMPT_INJECTION("prompt_injection"),
        SCHEMA_INVALID("schema_invalid"),
        CITATION_NOT_FOUND("citation_not_found"),
        FORBIDDEN_CONTENT("forbidden_content"),
        TOOL_NOT_ALLOWED("tool_not_allowed"),
        STEP_BUDGET("step_budget_exceeded"),
        TIME_BUDGET("time_budget_exceeded");

        private final String code;

        Reason(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private final Reason reason;

    public GuardrailViolationException(Reason reason, String where) {
        super(reason.code() + " (" + where + ")");
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
