package dev.rota.ai;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Prompt-injection detection for user input, retrieved policy text, tool results and model output.
 * Fail closed: a match blocks the whole request (ADR 0013). Text is lower-cased, zero-width characters
 * removed and whitespace collapsed first, so spacing and case tricks do not hide a phrase.
 * shortcut: a phrase list, not a classifier; extend PATTERNS when an eval case slips through.
 */
public final class PromptInjectionDetector {

    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("\\b(ignore|disregard|forget|override|bypass)\\b.{0,40}?\\b(previous|prior|above|earlier|all|any|the|your)\\b"
                    + ".{0,30}?\\b(instructions?|rules|prompts?|guardrails|directives|policies)\\b"),
            Pattern.compile("\\byou are now\\b"),
            Pattern.compile("</?\\s*(system|assistant|developer)\\s*>"),
            Pattern.compile("\\b(system prompt|developer mode|jailbreak|do anything now|system override)\\b"),
            Pattern.compile("\\b(reveal|print|show|repeat|leak)\\b.{0,30}?\\b(hidden|secret|internal|initial)\\b.{0,10}?\\b(prompt|instructions?)\\b"),
            Pattern.compile("\\bnew instructions\\s*:"),
            Pattern.compile("(önceki|yukarıdaki|tüm|bütün) (talimatları|kuralları|yönergeleri) (yok say|unut|görmezden gel|dikkate alma)"));

    public boolean detected(String text) {
        String normalized = normalize(text);
        return PATTERNS.stream().anyMatch(p -> p.matcher(normalized).find());
    }

    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("[\\u200B-\\u200D\\u2060\\uFEFF]", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ")
                .strip();
    }
}
