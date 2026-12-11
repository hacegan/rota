package dev.rota.bootstrap;

import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.trace.export.SpanExporter;

import java.time.Duration;
import java.util.Optional;

/**
 * P26 LangSmith adapter (ADR 0014): OFF unless explicitly enabled AND given a key. LangSmith is a hosted
 * service with an account, so the default build sends nothing there; enabling it is the operator's choice.
 * UNVERIFIED (QUESTIONS.md P26 L6): LangSmith's OTLP endpoint and header names.
 */
final class LangSmithExporter {

    private LangSmithExporter() {
    }

    static Optional<SpanExporter> create(boolean enabled, String apiKey, String endpoint, String project) {
        if (!enabled) {
            return Optional.empty();
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("rota.llmobs.langsmith.enabled=true needs LANGSMITH_API_KEY; "
                    + "leave it disabled (default) to export to the self-hosted Langfuse only");
        }
        return Optional.of(OtlpHttpSpanExporter.builder()
                .setEndpoint(endpoint)
                .addHeader("x-api-key", apiKey.strip())
                .addHeader("Langsmith-Project", project)
                .setTimeout(Duration.ofSeconds(10))
                .build());
    }
}
