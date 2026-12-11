package dev.rota.bootstrap;

import dev.rota.application.ArtifactNotFoundException;
import dev.rota.ai.AiModeException;
import dev.rota.ai.AiRequestException;
import dev.rota.ai.CassetteMissException;
import dev.rota.ai.GuardrailViolationException;
import dev.rota.application.ArtifactStoreException;
import dev.rota.application.SolverBusyException;
import dev.rota.application.StorageUnavailableException;
import dev.rota.application.InvalidKnowledgeQueryException;
import dev.rota.application.RosterNotFoundException;
import dev.rota.application.UnknownFixtureException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps use-case exceptions to the error bodies in rota.yaml. P18: any other runtime exception becomes a
 * fixed body without message, class name or stack trace (ASVS V7.4); details go to the server log only.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(UnknownFixtureException.class)
    public ResponseEntity<ErrorResponse> unknownFixture(UnknownFixtureException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse(ErrorResponse.UNKNOWN_FIXTURE, e.getMessage()));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> missingParameter(MissingServletRequestParameterException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse(ErrorResponse.MISSING_PARAMETER,
                        "missing query parameter '" + e.getParameterName() + "'"));
    }

    @ExceptionHandler(RosterNotFoundException.class)
    public ResponseEntity<ErrorResponse> rosterNotFound(RosterNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse(ErrorResponse.ROSTER_NOT_FOUND, e.getMessage()));
    }

    /** P23 (profile aws): no artifact with this id. */
    @ExceptionHandler(ArtifactNotFoundException.class)
    public ResponseEntity<ErrorResponse> artifactNotFound(ArtifactNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse(ErrorResponse.ARTIFACT_NOT_FOUND, e.getMessage()));
    }

    /**
     * P23: S3/LocalStack unreachable or failing. Fixed message (no SDK text, ASVS V7.4); details go to the log.
     * Export only reads the roster, so nothing was lost: the call can be repeated.
     */
    @ExceptionHandler(ArtifactStoreException.class)
    public ResponseEntity<ErrorResponse> artifactStoreUnavailable(ArtifactStoreException e) {
        LOG.error("artifact store call failed", e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ErrorResponse(ErrorResponse.ARTIFACT_STORE_UNAVAILABLE,
                        "artifact store unavailable; the roster is unchanged, try again later"));
    }

    /** P24 (profile rag): blank / too long query or k out of range. The message names the rule, not the value. */
    @ExceptionHandler(InvalidKnowledgeQueryException.class)
    public ResponseEntity<ErrorResponse> invalidKnowledgeQuery(InvalidKnowledgeQueryException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse(ErrorResponse.INVALID_PARAMETER, e.getMessage()));
    }

    /** P25 (profile ai): blank / too long text, bad roster id. */
    @ExceptionHandler(AiRequestException.class)
    public ResponseEntity<ErrorResponse> invalidAiRequest(AiRequestException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse(ErrorResponse.INVALID_PARAMETER, e.getMessage()));
    }

    /** P25: a guardrail failed closed. The message names the rule only, never the offending text. */
    @ExceptionHandler(GuardrailViolationException.class)
    public ResponseEntity<ErrorResponse> guardrailBlocked(GuardrailViolationException e) {
        return ResponseEntity.status(422)
                .body(new ErrorResponse(ErrorResponse.AI_GUARDRAIL_BLOCKED, "blocked by guardrail: " + e.reason().code()));
    }

    /** P25: rota.ai.mode=mcp-host, the app does not reason. */
    @ExceptionHandler(AiModeException.class)
    public ResponseEntity<ErrorResponse> aiMode(AiModeException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse(ErrorResponse.AI_MODE_UNSUPPORTED, e.getMessage()));
    }

    /** P25: no recorded answer for this prompt; nothing is invented. The hash tells what to record. */
    @ExceptionHandler(CassetteMissException.class)
    public ResponseEntity<ErrorResponse> cassetteMiss(CassetteMissException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ErrorResponse(ErrorResponse.AI_CASSETTE_MISS, "no recorded answer for prompt hash " + e.hash()));
    }

    /** P27 (profile resilience): solver pool full or result not ready in time. Nothing was stored. */
    @ExceptionHandler(SolverBusyException.class)
    public ResponseEntity<ErrorResponse> solverBusy(SolverBusyException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "5")
                .body(new ErrorResponse(ErrorResponse.SOLVER_BUSY, "solver busy; nothing was stored, try again later"));
    }

    /** P27 (profiles postgres,resilience): roster store down or its circuit breaker open. Fixed message, no driver text. */
    @ExceptionHandler(StorageUnavailableException.class)
    public ResponseEntity<ErrorResponse> storageUnavailable(StorageUnavailableException e) {
        LOG.warn("roster store unavailable: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "30")
                .body(new ErrorResponse(ErrorResponse.STORAGE_UNAVAILABLE, "roster store unavailable; try again later"));
    }

    /** Catch-all; the specific handlers above win for their types. Spring's own web errors keep their status. */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ErrorResponse> unexpected(RuntimeException e) {
        if (e instanceof org.springframework.web.ErrorResponse web) {
            return ResponseEntity.status(web.getStatusCode())
                    .body(new ErrorResponse(ErrorResponse.REQUEST_REJECTED, "request rejected"));
        }
        LOG.error("unhandled exception", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ErrorResponse(ErrorResponse.INTERNAL_ERROR, "internal error"));
    }
}
