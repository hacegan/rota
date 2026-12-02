package dev.rota.saga;

/** Steps of the publish-repair saga, in execution order ({@link #position()} is 1-based). */
public enum SagaStep {
    LOAD_DOSSIER,
    VALIDATE_REPAIR,
    PERSIST_READ_MODEL,
    EMIT_ROSTER_REPAIRED,
    MARK_PUBLISHED;

    public int position() {
        return ordinal() + 1;
    }
}
