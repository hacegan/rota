package dev.rota.ai;

/** Malformed AI request (blank or too long text, bad roster id). REST: 400 invalid_parameter. */
public final class AiRequestException extends RuntimeException {

    public AiRequestException(String message) {
        super(message);
    }
}
