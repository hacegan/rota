package dev.rota.ai;

/** No recorded response for this prompt. The cassette never invents one. REST: 503 ai_cassette_miss. */
public final class CassetteMissException extends RuntimeException {

    private final String hash;

    public CassetteMissException(String hash) {
        super("no cassette entry for prompt hash " + hash + " (fixtures/ai/cassettes.json); nothing was invented");
        this.hash = hash;
    }

    public String hash() {
        return hash;
    }
}
