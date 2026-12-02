package dev.rota.saga;

import java.util.List;

/**
 * A saga with its step history (rota.yaml schema {@code Saga}). Times are ISO-8601 UTC strings, so
 * the JSON does not depend on Jackson's java.time settings. Steps that never started are absent.
 */
public record SagaView(String sagaId, String sagaType, String fixture, String status, String rosterId,
                       List<String> pinnedSeatIds, String pinsReleasedAt, String error, String createdAt,
                       String updatedAt, List<Step> steps) {

    public SagaView {
        pinnedSeatIds = List.copyOf(pinnedSeatIds);
        steps = List.copyOf(steps);
    }

    public record Step(String step, String status, String detail, String error, String compensation,
                       String startedAt, String finishedAt, String compensatedAt) {
    }
}
