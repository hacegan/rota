package dev.rota.ai;

/** The operation needs reasoning, but rota.ai.mode=mcp-host (the MCP host reasons). REST: 409. */
public final class AiModeException extends RuntimeException {

    public AiModeException(String message) {
        super(message);
    }
}
