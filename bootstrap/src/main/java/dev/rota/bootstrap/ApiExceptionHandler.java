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
import org.springframework.core.MethodParameter;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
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

    /**
     * P28: a query parameter or path id broke its Bean Validation constraint. Raised by Spring MVC before the
     * handler runs, so the use case (and the solver) is never called. The message names the parameter and
     * the rule, never the rejected value.
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorResponse> invalidParameter(HandlerMethodValidationException e) {
        String detail = e.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> describe(parameterName(result.getMethodParameter()), error)))
                .sorted()
                .findFirst()
                .orElse("request parameters are invalid");
        return invalid(detail);
    }

    /** P28: a @Valid request body broke a constraint (same 400 body as a bad query parameter). */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> invalidBody(MethodArgumentNotValidException e) {
        String detail = e.getBindingResult().getAllErrors().stream()
                .map(error -> describe("body", error))
                .sorted()
                .findFirst()
                .orElse("request body is invalid");
        return invalid(detail);
    }

    private static ResponseEntity<ErrorResponse> invalid(String detail) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse(ErrorResponse.INVALID_PARAMETER, detail));
    }

    /**
     * "fixture: must not be blank"; a body field error names the field ("question: is too long"). The rule text
     * is fixed English keyed by the constraint, not the validator's localized message, so the body is the same
     * whatever Accept-Language says; the limits themselves are in rota.yaml.
     */
    private static String describe(String name, MessageSourceResolvable error) {
        String target = error instanceof FieldError field ? field.getField() : name;
        String[] codes = error.getCodes();
        String constraint = codes == null || codes.length == 0 ? "" : codes[codes.length - 1];
        String rule = switch (constraint) {
            case "NotBlank" -> "must not be blank";
            case "Size" -> "is too long";
            case "Pattern" -> "has an invalid format";
            case "Min" -> "is below the minimum";
            case "Max" -> "is above the maximum";
            default -> "is invalid";
        };
        return target + ": " + rule;
    }

    private static String parameterName(MethodParameter parameter) {
        RequestParam query = parameter.getParameterAnnotation(RequestParam.class);
        if (query != null && !query.value().isEmpty()) {
            return query.value();
        }
        PathVariable path = parameter.getParameterAnnotation(PathVariable.class);
        if (path != null && !path.value().isEmpty()) {
            return path.value();
        }
        String name = parameter.getParameterName();
        return name != null ? name : "parameter";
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
