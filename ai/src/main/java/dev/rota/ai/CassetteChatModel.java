package dev.rota.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Deterministic {@link ChatModel} (P25, ADR 0013): replays responses recorded in fixtures/ai/cassettes.json,
 * keyed by {@link #promptHash}. A miss throws {@link CassetteMissException}; it never invents an answer.
 * There is no external model behind it: no network, no key, no account.
 */
public final class CassetteChatModel implements ChatModel {

    /** Model id reported in telemetry (gen_ai.request.model); not a real model, a set of recordings. */
    public static final String MODEL_ID = "rota-cassette-v1";

    private final Map<String, String> responses;

    public CassetteChatModel(Map<String, String> responses) {
        this.responses = Map.copyOf(responses);
    }

    public static CassetteChatModel load(Path file) {
        try {
            Cassette cassette = JsonMapper.builder().build().readValue(Files.readString(file, StandardCharsets.UTF_8), Cassette.class);
            Map<String, String> responses = new HashMap<>();
            for (CassetteEntry entry : cassette.entries()) {
                if (responses.put(entry.hash(), entry.response()) != null) {
                    throw new IllegalStateException("duplicate cassette hash " + entry.hash() + " in " + file);
                }
            }
            return new CassetteChatModel(responses);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read cassette " + file, e);
        }
    }

    /** {@code rota.ai.cassette-file}, or fixtures/ai/cassettes.json found upwards. */
    public static Path locate(String configured) {
        return RepoPaths.locate(configured, "fixtures/ai/cassettes.json");
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        String hash = promptHash(prompt.getInstructions());
        String response = responses.get(hash);
        if (response == null) {
            throw new CassetteMissException(hash);
        }
        return response(response);
    }

    static ChatResponse response(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    /**
     * SHA-256 (hex) of the canonical prompt: for every message that is not a context message, its type name,
     * a newline, its normalized text, then "\n---\n". Context messages (retrieved policies, tool results,
     * roster scope) are left out on purpose: they are scanned by the guardrails, but they carry retrieval
     * scores and generated ids that would make a recording machine-specific.
     */
    public static String promptHash(List<Message> messages) {
        StringBuilder canonical = new StringBuilder();
        for (Message message : messages) {
            String text = Prompts.normalize(message.getText());
            if (text.startsWith(Prompts.CONTEXT_MARKER)) {
                continue;
            }
            canonical.append(message.getMessageType().name()).append('\n').append(text).append("\n---\n");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public int size() {
        return responses.size();
    }

    /** The file also carries a free-text "description"; only entries matter. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Cassette(List<CassetteEntry> entries) {
    }

    public record CassetteEntry(String hash, String note, String response) {
    }
}
