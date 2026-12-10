package dev.rota.application;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a document into chunks of at most {@code maxChars} characters on paragraph boundaries (blank lines),
 * so a chunk never cuts a sentence of a normal paragraph. A single paragraph longer than the limit is split on
 * whitespace. Deterministic: the same text always gives the same chunks (stable chunk ids, P24 test 2).
 */
public final class TextChunker {

    public static final int DEFAULT_MAX_CHARS = 600;

    private TextChunker() {
    }

    public static List<String> chunk(String text, int maxChars) {
        if (maxChars < 50) {
            throw new IllegalArgumentException("maxChars must be at least 50: " + maxChars);
        }
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String raw : text.replace("\r\n", "\n").split("\n\\s*\n")) {
            String paragraph = raw.strip().replaceAll("\\s+", " ");
            if (paragraph.isEmpty()) {
                continue;
            }
            for (String piece : splitLong(paragraph, maxChars)) {
                if (current.length() > 0 && current.length() + 1 + piece.length() > maxChars) {
                    chunks.add(current.toString());
                    current.setLength(0);
                }
                if (current.length() > 0) {
                    current.append(' ');
                }
                current.append(piece);
            }
        }
        if (current.length() > 0) {
            chunks.add(current.toString());
        }
        return chunks;
    }

    private static List<String> splitLong(String paragraph, int maxChars) {
        List<String> pieces = new ArrayList<>();
        StringBuilder piece = new StringBuilder();
        for (String word : paragraph.split(" ")) {
            if (piece.length() > 0 && piece.length() + 1 + word.length() > maxChars) {
                pieces.add(piece.toString());
                piece.setLength(0);
            }
            if (piece.length() > 0) {
                piece.append(' ');
            }
            piece.append(word.length() > maxChars ? word.substring(0, maxChars) : word);
        }
        if (piece.length() > 0) {
            pieces.add(piece.toString());
        }
        return pieces;
    }
}
