package dev.rota.ai;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.core.Ordered;

import java.time.Instant;
import java.util.Map;

/**
 * Outermost advisor: every model call and its outcome (allowed, blocked by a guardrail, cassette miss) goes
 * to the append-only {@link AuditLog}. The hash is the one the cassette keys on (context left out).
 */
public final class AuditAdvisor implements CallAdvisor {

    public static final String SUBJECT = "rota.ai.subject";

    private final AuditLog audit;

    public AuditAdvisor(AuditLog audit) {
        this.audit = audit;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        String subject = String.valueOf(request.context().getOrDefault(SUBJECT, "-"));
        String hash = CassetteChatModel.promptHash(request.prompt().getInstructions());
        // P26: the same outcome also goes to the interaction trace (observability), when there is one.
        AiTrace trace = request.context().get(AiTrace.CONTEXT_KEY) instanceof AiTrace t ? t : null;
        Instant start = trace == null ? null : trace.now();
        try {
            ChatClientResponse response = chain.nextCall(request);
            audit.append("model_call", subject, "ALLOWED", "ok", Map.of("promptHash", hash));
            step(trace, hash, start, "ALLOWED");
            return response;
        } catch (GuardrailViolationException e) {
            audit.append("model_call", subject, "BLOCKED", e.reason().code(), Map.of("promptHash", hash));
            step(trace, hash, start, "BLOCKED");
            throw e;
        } catch (CassetteMissException e) {
            audit.append("model_call", subject, "ERROR", "cassette_miss", Map.of("promptHash", e.hash()));
            step(trace, e.hash(), start, "ERROR");
            throw e;
        }
    }

    private static void step(AiTrace trace, String hash, Instant start, String outcome) {
        if (trace != null) {
            trace.step(hash, start, outcome);
        }
    }

    @Override
    public String getName() {
        return "rota-audit";
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1000;
    }
}
