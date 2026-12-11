package dev.rota.ai;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P25 test 1: the cassette is deterministic and never invents an answer. */
class CassetteChatModelTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void sameInputGivesIdenticalOutputHash() throws Exception {
        AiTestKit kit = AiTestKit.cassette();
        String question = "Why are some seats on this roster left empty?";

        String first = sha256(JSON.writeValueAsString(kit.ai.explain(AiTestKit.ROSTER_ID, question)));
        String second = sha256(JSON.writeValueAsString(AiTestKit.cassette().ai.explain(AiTestKit.ROSTER_ID, question)));

        assertEquals(first, second);
    }

    @Test
    void keyLeavesOutContextButNotTheQuestion() {
        List<Message> base = List.of(new SystemMessage("s"), new UserMessage("task: explain\nquestion: q"));
        List<Message> withContext = List.of(new SystemMessage("s"), new UserMessage("task: explain\nquestion: q"),
                Prompts.context("Roster in scope: r42"));
        List<Message> crlf = List.of(new SystemMessage("s\r\n"), new UserMessage("task: explain\r\nquestion: q"));
        List<Message> other = List.of(new SystemMessage("s"), new UserMessage("task: explain\nquestion: other"));

        assertEquals(CassetteChatModel.promptHash(base), CassetteChatModel.promptHash(withContext));
        assertEquals(CassetteChatModel.promptHash(base), CassetteChatModel.promptHash(crlf));
        assertNotEquals(CassetteChatModel.promptHash(base), CassetteChatModel.promptHash(other));
    }

    @Test
    void missIsAnExplicitErrorNeverAnInventedAnswer() {
        CassetteChatModel model = new CassetteChatModel(Map.of());
        Prompt prompt = new Prompt(List.of(new UserMessage("anything")));

        CassetteMissException miss = assertThrows(CassetteMissException.class, () -> model.call(prompt));
        assertEquals(CassetteChatModel.promptHash(prompt.getInstructions()), miss.hash());

        AiTestKit kit = AiTestKit.cassette();
        assertThrows(CassetteMissException.class,
                () -> kit.ai.explain(AiTestKit.ROSTER_ID, "A question nobody recorded an answer for?"));
    }

    @Test
    void repositoryCassetteLoadsWithUniqueHashes() {
        CassetteChatModel model = CassetteChatModel.load(CassetteChatModel.locate(""));
        assertTrue(model.size() >= 10, "cassette entries: " + model.size());
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
