package dev.rota.bootstrap;

/** JSON error body (rota.yaml schema {@code Error}): a stable code plus a readable message. */
public record ErrorResponse(String error, String message) {

    public static final String UNKNOWN_FIXTURE = "unknown_fixture";
    public static final String MISSING_PARAMETER = "missing_parameter";
    public static final String ROSTER_NOT_FOUND = "roster_not_found";
    public static final String INVALID_PARAMETER = "invalid_parameter";
    public static final String JOB_NOT_FOUND = "job_not_found";
    public static final String SAGA_NOT_FOUND = "saga_not_found";
    public static final String INTERNAL_ERROR = "internal_error";
    public static final String REQUEST_REJECTED = "request_rejected";
    public static final String PAYLOAD_TOO_LARGE = "payload_too_large";
    public static final String ARTIFACT_NOT_FOUND = "artifact_not_found";
    public static final String ARTIFACT_STORE_UNAVAILABLE = "artifact_store_unavailable";
    public static final String AI_GUARDRAIL_BLOCKED = "ai_guardrail_blocked";
    public static final String AI_MODE_UNSUPPORTED = "ai_mode_unsupported";
    public static final String AI_CASSETTE_MISS = "ai_cassette_miss";
    public static final String SOLVER_BUSY = "solver_busy";
    public static final String STORAGE_UNAVAILABLE = "storage_unavailable";
}
