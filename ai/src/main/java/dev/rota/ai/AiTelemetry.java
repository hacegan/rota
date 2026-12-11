package dev.rota.ai;

/**
 * Export port for finished {@link AiTrace}s (P26). The AI layer does not know OpenTelemetry; the adapter lives
 * in bootstrap under profile llmobs. Export is best-effort: a failing exporter never changes an answer (the
 * append-only {@link AuditLog} stays the record of every decision).
 */
@FunctionalInterface
public interface AiTelemetry {

    void export(AiTrace trace);

    /** Default outside profile llmobs: nothing is exported. */
    static AiTelemetry none() {
        return trace -> {
        };
    }
}
