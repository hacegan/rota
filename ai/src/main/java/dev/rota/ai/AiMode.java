package dev.rota.ai;

/** Property {@code rota.ai.mode} (P25, ADR 0013). */
public enum AiMode {

    /** The deterministic {@link CassetteChatModel} answers from recorded fixtures; a miss is an error. */
    CASSETTE("cassette"),
    /** The app does not reason: an MCP host reads the tools and sends its answer to submitExplanation. */
    MCP_HOST("mcp-host");

    private final String value;

    AiMode(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static AiMode parse(String value) {
        String v = value == null ? "" : value.strip();
        for (AiMode mode : values()) {
            if (mode.value.equals(v)) {
                return mode;
            }
        }
        throw new IllegalStateException("rota.ai.mode must be 'cassette' or 'mcp-host', was '" + v + "'");
    }
}
