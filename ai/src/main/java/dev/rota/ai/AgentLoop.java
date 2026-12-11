package dev.rota.ai;

import dev.rota.ai.GuardrailViolationException.Reason;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bounded agent loop (P25): at most {@link #MAX_STEPS} model calls and a wall-clock budget, iterative (no
 * recursion). Each step the model either calls one read-only tool or answers. Exceeding a budget fails
 * closed. Every call goes through the ChatClient advisor chain (audit, retrieval, guardrail).
 */
public final class AgentLoop {

    public static final int MAX_STEPS = 5;

    private final ChatClient chat;
    private final ReadOnlyTools tools;
    private final AuditLog audit;
    private final JsonMapper mapper;
    private final Clock clock;
    private final Duration budget;
    private final int maxSteps;

    AgentLoop(ChatClient chat, ReadOnlyTools tools, AuditLog audit, JsonMapper mapper, Clock clock, Duration budget,
              int maxSteps) {
        if (maxSteps < 1 || maxSteps > MAX_STEPS) {
            throw new IllegalArgumentException("rota.ai.max-steps must be 1.." + MAX_STEPS + ", was " + maxSteps);
        }
        if (budget.isNegative() || budget.isZero()) {
            throw new IllegalArgumentException("rota.ai.time-budget must be positive");
        }
        this.chat = chat;
        this.tools = tools;
        this.audit = audit;
        this.mapper = mapper;
        this.clock = clock;
        this.budget = budget;
        this.maxSteps = maxSteps;
    }

    /** Returns the raw report draft JSON of the final step; validation is the caller's (Guardrails). */
    String explain(String rosterId, String question, AiTrace trace) {
        Instant deadline = clock.instant().plus(budget);
        List<Message> messages = new ArrayList<>(List.of(
                new SystemMessage(Prompts.EXPLAIN),
                new UserMessage(Prompts.explainUser(question)),
                Prompts.context("Roster in scope: " + rosterId + ". Use \"" + ReadOnlyTools.SCOPE + "\" in tool arguments.")));
        for (int step = 1; step <= maxSteps; step++) {
            requireTime(deadline, step);
            String raw = call(messages, question, rosterId, trace);
            Step parsed = parse(raw);
            if ("final".equals(parsed.action()) && parsed.report() != null) {
                return mapper.writeValueAsString(parsed.report());
            }
            if (!"tool".equals(parsed.action())) {
                throw new GuardrailViolationException(Reason.SCHEMA_INVALID, "agent step " + step);
            }
            Instant toolStart = trace.now();
            String result = tools.invoke(parsed.tool(), parsed.arguments() == null ? Map.of() : parsed.arguments(), rosterId);
            trace.tool(parsed.tool(), toolStart);
            audit.append("tool_call", rosterId, "ALLOWED", parsed.tool(), Map.of("step", step));
            messages.add(new AssistantMessage(raw));
            messages.add(Prompts.context("Tool result " + parsed.tool() + ":\n" + result));
        }
        throw new GuardrailViolationException(Reason.STEP_BUDGET, maxSteps + " steps");
    }

    /** One model call, no tools: returns the raw proposal draft JSON. */
    String propose(String text, AiTrace trace) {
        Instant deadline = clock.instant().plus(budget);
        requireTime(deadline, 1);
        return call(List.of(new SystemMessage(Prompts.PROPOSE), new UserMessage(Prompts.proposeUser(text))), text, "propose-rule", trace);
    }

    private String call(List<Message> messages, String query, String subject, AiTrace trace) {
        ChatClientResponse response = chat.prompt(new Prompt(List.copyOf(messages)))
                .advisors(a -> a.param(RetrievalAdvisor.QUERY, query).param(AuditAdvisor.SUBJECT, subject)
                        .param(AiTrace.CONTEXT_KEY, trace))
                .call()
                .chatClientResponse();
        return response.chatResponse().getResult().getOutput().getText();
    }

    private void requireTime(Instant deadline, int step) {
        if (!clock.instant().isBefore(deadline)) {
            throw new GuardrailViolationException(Reason.TIME_BUDGET, "before step " + step);
        }
    }

    private Step parse(String raw) {
        if (raw != null) {
            try {
                return mapper.readValue(raw, Step.class);
            } catch (JacksonException e) {
                // fall through
            }
        }
        throw new GuardrailViolationException(Reason.SCHEMA_INVALID, "agent step is not JSON");
    }

    /** {"action":"tool","tool":...,"arguments":{...}} or {"action":"final","report":{...}}. */
    public record Step(String action, String tool, Map<String, Object> arguments, JsonNode report) {
    }
}
