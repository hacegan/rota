package dev.rota.bootstrap;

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
