package dev.rota.application;

/**
 * The bounded solver pool is full (or the wait for a result ran out). Nothing was stored; the call can be
 * repeated later. REST: 503 solver_busy.
 */
public final class SolverBusyException extends RuntimeException {

    public SolverBusyException(String message) {
        super(message);
    }
}
