package dev.rota.ai;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.concurrent.atomic.AtomicInteger;

/** Test ChatModel that always answers the same text and counts its calls. */
final class ScriptedChatModel implements ChatModel {

    final AtomicInteger calls = new AtomicInteger();
    private final String answer;

    ScriptedChatModel(String answer) {
        this.answer = answer;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        calls.incrementAndGet();
        return CassetteChatModel.response(answer);
    }
}
