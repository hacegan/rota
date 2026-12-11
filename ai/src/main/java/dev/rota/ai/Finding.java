package dev.rota.ai;

import com.fasterxml.jackson.annotation.JsonInclude;

/** One statement of an {@link ExplanationReport}; seatId is optional (omitted, not null, in JSON). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Finding(String statement, String evidence, String seatId) {
}
