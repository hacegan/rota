package dev.rota.ai;

import dev.rota.application.GetRoster;
import dev.rota.application.PolicySource;
import dev.rota.application.SearchKnowledge;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;

/**
 * Spring AI layer (P25, ADR 0013), only under Spring profile {@code ai} (which pulls in {@code rag} as a
 * profile group: retrieval and citations use the P24 corpus). No external LLM, no key, no account.
 * Properties (application-ai.properties): {@code rota.ai.mode} cassette | mcp-host, {@code .cassette-file}
 * [blank = fixtures/ai/cassettes.json found upwards], {@code .max-steps} (1..5), {@code .time-budget},
 * {@code .audit-log}. P26: an {@link AiTelemetry} bean (profile llmobs) receives every interaction trace;
 * without one nothing is exported. The MCP server itself is Spring AI's auto-configuration, enabled only by this profile.
 */
@Configuration(proxyBeanMethods = false)
@Profile("ai")
public class AiConfiguration {

    @Bean
    AuditLog aiAuditLog(@Value("${rota.ai.audit-log:target/ai-audit.jsonl}") String file, Clock clock) {
        return new AuditLog(Path.of(file), clock);
    }

    @Bean
    AiService aiService(@Value("${rota.ai.mode:cassette}") String mode,
                        @Value("${rota.ai.cassette-file:}") String cassetteFile,
                        @Value("${rota.ai.max-steps:5}") int maxSteps,
                        @Value("${rota.ai.time-budget:PT20S}") String timeBudget,
                        GetRoster getRoster, SearchKnowledge searchKnowledge, PolicySource policySource,
                        AuditLog aiAuditLog, Clock clock, ObjectProvider<AiTelemetry> telemetry) {
        AiMode aiMode = AiMode.parse(mode);
        CassetteChatModel model = aiMode == AiMode.CASSETTE ? CassetteChatModel.load(CassetteChatModel.locate(cassetteFile)) : null;
        return AiEngine.create(aiMode, model, getRoster, searchKnowledge, policySource, aiAuditLog, clock,
                Duration.parse(timeBudget), maxSteps, telemetry.getIfAvailable(AiTelemetry::none));
    }

    @Bean
    RotaMcpTools rotaMcpTools(AiService aiService) {
        return new RotaMcpTools(aiService);
    }

    @Bean
    ToolCallbackProvider rotaMcpToolCallbacks(RotaMcpTools rotaMcpTools) {
        return MethodToolCallbackProvider.builder().toolObjects(rotaMcpTools).build();
    }
}
