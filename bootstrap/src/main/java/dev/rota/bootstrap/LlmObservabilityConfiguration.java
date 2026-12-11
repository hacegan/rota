package dev.rota.bootstrap;

import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * P26 (profile {@code llmobs}, ADR 0014): LLM observability for the AI layer. Combine with profile ai
 * ({@code ai,llmobs}); start the stack with scripts/dev-up.ps1 -Stack minio, then -Stack llmobs.
 * <ul>
 *   <li>Langfuse, self-hosted (platform/compose/llmobs.yml): OTLP/HTTP with the project's public/secret key
 *       (Basic auth). The endpoint must be on this machine (loopback); a remote Langfuse is refused.</li>
 *   <li>LangSmith: an adapter that is OFF by default. It is added only with
 *       {@code rota.llmobs.langsmith.enabled=true} AND a non-blank key (env LANGSMITH_API_KEY);
 *       enabled without a key fails startup. Same curated spans as Langfuse, nothing more.</li>
 * </ul>
 * Keys come from the environment (.env, never committed); application-llmobs.properties holds no secret.
 */
@Configuration(proxyBeanMethods = false)
@Profile("llmobs")
public class LlmObservabilityConfiguration {

    @Bean(destroyMethod = "close")
    LlmObsTelemetry llmObsTelemetry(@Value("${rota.llmobs.langfuse.endpoint}") String endpoint,
                                    @Value("${rota.llmobs.langfuse.public-key:}") String publicKey,
                                    @Value("${rota.llmobs.langfuse.secret-key:}") String secretKey,
                                    @Value("${rota.llmobs.export-delay:PT1S}") String exportDelay,
                                    @Value("${rota.llmobs.langsmith.enabled:false}") boolean langSmithEnabled,
                                    @Value("${rota.llmobs.langsmith.api-key:}") String langSmithKey,
                                    @Value("${rota.llmobs.langsmith.endpoint:https://api.smith.langchain.com/otel/v1/traces}") String langSmithEndpoint,
                                    @Value("${rota.llmobs.langsmith.project:rota}") String langSmithProject) {
        List<SpanExporter> exporters = new ArrayList<>();
        exporters.add(langfuse(endpoint, publicKey, secretKey));
        LangSmithExporter.create(langSmithEnabled, langSmithKey, langSmithEndpoint, langSmithProject).ifPresent(exporters::add);
        return new LlmObsTelemetry(exporters, Duration.parse(exportDelay));
    }

    static SpanExporter langfuse(String endpoint, String publicKey, String secretKey) {
        if (publicKey.isBlank() || secretKey.isBlank()) {
            throw new IllegalStateException("profile llmobs: set LANGFUSE_INIT_PROJECT_PUBLIC_KEY and LANGFUSE_INIT_PROJECT_SECRET_KEY "
                    + "(the keys of the self-hosted project, see .env.example)");
        }
        requireLoopback(endpoint);
        String basic = Base64.getEncoder().encodeToString((publicKey.strip() + ":" + secretKey.strip()).getBytes(StandardCharsets.UTF_8));
        return OtlpHttpSpanExporter.builder()
                .setEndpoint(endpoint)
                .addHeader("Authorization", "Basic " + basic)
                .setTimeout(Duration.ofSeconds(10))
                .build();
    }

    /** Self-hosted only: Langfuse runs on this machine (ADR 0014). */
    static void requireLoopback(String endpoint) {
        String host = URI.create(endpoint).getHost();
        boolean loopback;
        try {
            loopback = host != null && ("localhost".equalsIgnoreCase(host) || InetAddress.getByName(host).isLoopbackAddress());
        } catch (UnknownHostException e) {
            loopback = false;
        }
        if (!loopback) {
            throw new IllegalStateException("rota.llmobs.langfuse.endpoint must be a loopback address (self-hosted Langfuse), was host " + host);
        }
    }
}
