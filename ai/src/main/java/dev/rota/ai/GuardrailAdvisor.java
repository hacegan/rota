package dev.rota.ai;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.Ordered;

import java.util.ArrayList;
import java.util.List;

/**
 * Last advisor before the model: user input and every context message (retrieved policies, tool results)
 * are scanned for prompt injection (fail closed, no model call), then all text is PII-redacted.
 * Output rules run on the parsed answer in {@link Guardrails}.
 */
public final class GuardrailAdvisor implements CallAdvisor {

    private final Guardrails guardrails;

    public GuardrailAdvisor(Guardrails guardrails) {
        this.guardrails = guardrails;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        List<Message> safe = new ArrayList<>();
        for (Message message : request.prompt().getInstructions()) {
            String text = message.getText();
            if (Prompts.isContext(message)) {
                guardrails.checkInput(text, "retrieved context");
            } else if (message.getMessageType() == MessageType.USER) {
                guardrails.checkInput(text, "user input");
            }
            safe.add(Prompts.withText(message, guardrails.redact(text)));
        }
        return chain.nextCall(request.mutate().prompt(new Prompt(safe, request.prompt().getOptions())).build());
    }

    @Override
    public String getName() {
        return "rota-guardrail";
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 3000;
    }
}
