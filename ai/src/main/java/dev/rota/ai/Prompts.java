package dev.rota.ai;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * Prompt texts and message helpers. Context messages (retrieved policies, tool results, roster scope) start
 * with {@link #CONTEXT_MARKER}: guardrails scan them for injection, and the cassette key leaves them out
 * (CassetteChatModel), so a recorded answer does not depend on retrieval scores or generated ids.
 */
public final class Prompts {

    public static final String CONTEXT_MARKER = "[[CONTEXT]]";

    static final String EXPLAIN = load("ai/prompts/explain.txt");
    static final String PROPOSE = load("ai/prompts/propose.txt");

    private Prompts() {
    }

    static String explainUser(String question) {
        return "task: explain\nquestion: " + question;
    }

    static String proposeUser(String text) {
        return "task: propose-rule\nrequest: " + text;
    }

    static Message context(String text) {
        return new SystemMessage(CONTEXT_MARKER + " " + text);
    }

    static boolean isContext(Message message) {
        return normalize(message.getText()).startsWith(CONTEXT_MARKER);
    }

    /** Line endings to \n, outer whitespace removed: a Windows checkout (CRLF) keys the same as Linux. */
    static String normalize(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n').strip();
    }

    static Message withText(Message message, String text) {
        return switch (message.getMessageType()) {
            case SYSTEM -> new SystemMessage(text);
            case USER -> new UserMessage(text);
            case ASSISTANT -> new AssistantMessage(text);
            default -> throw new IllegalArgumentException("unexpected message type " + message.getMessageType());
        };
    }

    private static String load(String resource) {
        try (InputStream in = Prompts.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("missing classpath resource " + resource);
            }
            return normalize(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
