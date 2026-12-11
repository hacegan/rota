package dev.rota.ai;

/** A quote from a policy document of fixtures/policies; checked against the corpus before it leaves the app. */
public record Citation(String documentId, String quote) {
}
