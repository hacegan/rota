package dev.rota.bootstrap;

import dev.rota.ai.AiTelemetry;
import dev.rota.ai.AiTrace;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.IdGenerator;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * P26 (profile llmobs, ADR 0014): turns every finished {@link AiTrace} into OpenTelemetry spans with GenAI
 * semantic-convention attributes and exports them over OTLP (Langfuse; LangSmith only when opted in).
 * <p>
 * Its own SdkTracerProvider, not the application's tracing (profile obs): only these curated spans leave,
 * never HTTP spans, URLs or headers. The OTel trace id is the interaction's id (also returned as
 * X-Rota-Trace-Id), so a request can be found in Langfuse.
 * <p>
 * Exported per interaction: kind, mode, model id, roster id, step count, tool names, prompt hashes,
 * guardrail stage/result/rule code, final decision, citation count, latency. Never exported: question,
 * prompt, answer, policy text, tool results, roster content, keys (no gen_ai input/output message attributes).
 */
final class LlmObsTelemetry implements AiTelemetry, AutoCloseable {

    static final String SCOPE = "dev.rota.ai";
    static final String GUARDRAIL_SPAN = "rota.ai.guardrail";

    /** Every attribute key this class can write. A test keeps it that way. */
    static final Set<String> ALLOWED_KEYS = Set.of(
            "gen_ai.operation.name", "gen_ai.provider.name", "gen_ai.request.model", "gen_ai.agent.name", "gen_ai.tool.name",
            "rota.ai.kind", "rota.ai.mode", "rota.ai.subject", "rota.ai.steps", "rota.ai.tool_calls",
            "rota.ai.decision", "rota.ai.reason", "rota.ai.citations", "rota.ai.latency_ms", "rota.ai.prompt_hash",
            "rota.ai.step", "rota.ai.step.outcome", "rota.ai.guardrail.stage", "rota.ai.guardrail.result",
            "rota.ai.guardrail.code", "langfuse.trace.name", "langfuse.observation.type");

    private final FixedTraceIds ids = new FixedTraceIds();
    private final SdkTracerProvider provider;
    private final Tracer tracer;

    LlmObsTelemetry(List<SpanExporter> exporters, Duration scheduleDelay) {
        if (exporters.isEmpty()) {
            throw new IllegalStateException("profile llmobs needs at least one span exporter");
        }
        SdkTracerProviderBuilder builder = SdkTracerProvider.builder()
                .setIdGenerator(ids)
                .setResource(Resource.getDefault().merge(Resource.create(Attributes.of(AttributeKey.stringKey("service.name"), "rota"))));
        for (SpanExporter exporter : exporters) {
            builder.addSpanProcessor(BatchSpanProcessor.builder(exporter).setScheduleDelay(scheduleDelay).build());
        }
        this.provider = builder.build();
        this.tracer = provider.get(SCOPE);
    }

    @Override
    public synchronized void export(AiTrace t) {
        String genAiProvider = "cassette".equals(t.mode()) ? "rota.cassette" : "mcp-host";
        ids.next(t.id());
        Span root;
        try {
            root = tracer.spanBuilder("rota.ai." + t.kind()).setNoParent().setSpanKind(SpanKind.INTERNAL)
                    .setStartTimestamp(t.start()).startSpan();
        } finally {
            ids.next(null);
        }
        root.setAttribute("gen_ai.operation.name", "explain".equals(t.kind()) ? "invoke_agent" : "chat");
        root.setAttribute("gen_ai.agent.name", "rota-" + t.kind());
        root.setAttribute("gen_ai.provider.name", genAiProvider);
        root.setAttribute("gen_ai.request.model", t.modelId());
        root.setAttribute("rota.ai.kind", t.kind());
        root.setAttribute("rota.ai.mode", t.mode());
        root.setAttribute("rota.ai.subject", t.subject());
        root.setAttribute("rota.ai.steps", t.steps().size());
        root.setAttribute("rota.ai.tool_calls", t.tools().size());
        root.setAttribute("rota.ai.decision", t.decision());
        root.setAttribute("rota.ai.reason", t.reason());
        root.setAttribute("rota.ai.citations", t.citations());
        root.setAttribute("rota.ai.latency_ms", t.latencyMillis());
        root.setAttribute("rota.ai.prompt_hash", t.lastPromptHash());
        root.setAttribute("langfuse.trace.name", "rota.ai." + t.kind());
        root.setAttribute("langfuse.observation.type", "agent");
        if (!t.decision().startsWith("ACCEPTED") && !"ALLOWED".equals(t.decision()) && !"PROPOSED_NOT_APPLIED".equals(t.decision())) {
            root.setStatus(StatusCode.ERROR, t.reason());
        }
        Context parent = Context.root().with(root);

        for (AiTrace.Step step : t.steps()) {
            Span span = tracer.spanBuilder("chat " + t.modelId()).setParent(parent).setSpanKind(SpanKind.CLIENT)
                    .setStartTimestamp(step.start()).startSpan();
            span.setAttribute("gen_ai.operation.name", "chat");
            span.setAttribute("gen_ai.provider.name", genAiProvider);
            span.setAttribute("gen_ai.request.model", t.modelId());
            span.setAttribute("rota.ai.step", step.number());
            span.setAttribute("rota.ai.prompt_hash", step.promptHash());
            span.setAttribute("rota.ai.step.outcome", step.outcome());
            span.setAttribute("langfuse.observation.type", "generation");
            span.end(step.end());
        }
        for (AiTrace.ToolCall tool : t.tools()) {
            Span span = tracer.spanBuilder("execute_tool " + tool.tool()).setParent(parent).setStartTimestamp(tool.start()).startSpan();
            span.setAttribute("gen_ai.operation.name", "execute_tool");
            span.setAttribute("gen_ai.tool.name", tool.tool());
            span.setAttribute("rota.ai.step", tool.step());
            span.setAttribute("langfuse.observation.type", "tool");
            span.end(tool.end());
        }
        for (AiTrace.GuardrailCheck check : t.guardrails()) {
            Span span = tracer.spanBuilder(GUARDRAIL_SPAN).setParent(parent).setStartTimestamp(check.start()).startSpan();
            span.setAttribute("rota.ai.guardrail.stage", check.stage());
            span.setAttribute("rota.ai.guardrail.result", check.result());
            span.setAttribute("rota.ai.guardrail.code", check.code());
            span.setAttribute("langfuse.observation.type", "guardrail");
            if ("FAIL".equals(check.result())) {
                span.setStatus(StatusCode.ERROR, check.code());
            }
            span.end(check.end());
        }
        root.end(t.end());
    }

    void flush() {
        provider.forceFlush().join(10, TimeUnit.SECONDS);
    }

    @Override
    public void close() {
        provider.close();
    }

    /** Root spans take the interaction's trace id; every other id stays random. */
    private static final class FixedTraceIds implements IdGenerator {

        private final IdGenerator random = IdGenerator.random();
        private volatile String next;

        void next(String traceId) {
            this.next = traceId;
        }

        @Override
        public String generateSpanId() {
            return random.generateSpanId();
        }

        @Override
        public String generateTraceId() {
            String id = next;
            return id != null ? id : random.generateTraceId();
        }
    }
}
