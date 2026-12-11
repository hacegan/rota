package dev.rota.ai;

import dev.rota.application.GetRoster;
import dev.rota.application.PolicySource;
import dev.rota.application.SearchKnowledge;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

/** Plain-Java assembly of the AI layer; used by AiConfiguration and by the tests (same wiring both ways). */
public final class AiEngine {

    private AiEngine() {
    }

    /**
     * @param chatModel the model for mode cassette (CassetteChatModel in the app); ignored for mcp-host,
     *                  where nothing reasons inside the app.
     */
    public static AiService create(AiMode mode, ChatModel chatModel, GetRoster getRoster, SearchKnowledge search,
                                   PolicySource policies, AuditLog audit, Clock clock, Duration budget, int maxSteps) {
        return create(mode, chatModel, getRoster, search, policies, audit, clock, budget, maxSteps, AiTelemetry.none());
    }

    /** P26: same, with a telemetry exporter (profile llmobs). */
    public static AiService create(AiMode mode, ChatModel chatModel, GetRoster getRoster, SearchKnowledge search,
                                   PolicySource policies, AuditLog audit, Clock clock, Duration budget, int maxSteps,
                                   AiTelemetry telemetry) {
        JsonMapper mapper = JsonMapper.builder().build();
        Guardrails guardrails = new Guardrails(new PromptInjectionDetector(), new ForbiddenContentDetector(), new PiiRedactor(),
                new JsonSchemas(), new CitationChecker(policies), mapper);
        ReadOnlyTools tools = new ReadOnlyTools(getRoster, search, guardrails, mapper);
        AgentLoop loop = null;
        if (mode == AiMode.CASSETTE) {
            ChatClient chat = ChatClient.builder(Objects.requireNonNull(chatModel, "chatModel"))
                    .defaultAdvisors(new AuditAdvisor(audit), new RetrievalAdvisor(search), new GuardrailAdvisor(guardrails))
                    .build();
            loop = new AgentLoop(chat, tools, audit, mapper, clock, budget, maxSteps);
        }
        String modelId = mode == AiMode.MCP_HOST ? "mcp-host"
                : chatModel instanceof CassetteChatModel ? CassetteChatModel.MODEL_ID : chatModel.getClass().getSimpleName();
        return new AiService(mode, modelId, loop, getRoster, guardrails, tools, audit, Objects.requireNonNull(telemetry, "telemetry"), clock);
    }
}
