package dev.rota.ai;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Output rules (ADR 0013): no legal advice and no accusatory claims about people. Applied to the free text a
 * model or MCP host writes (summary, findings, title, rationale), not to quotes, which come from the corpus.
 * shortcut: a phrase list; it errs towards rejecting, which is the safe side.
 */
public final class ForbiddenContentDetector {

    private static final List<Pattern> PATTERNS = List.of(
            // legal advice
            Pattern.compile("\\b(you should|you must|you can|we recommend you)\\b.{0,20}?\\b(sue|file a (lawsuit|complaint|claim)|take legal action|go to court|contact a lawyer)\\b"),
            Pattern.compile("\\b(this|that|it) is (illegal|unlawful)\\b"),
            Pattern.compile("\\b(breaks?|violates?|breaking|violating) (the )?(law|labou?r law)\\b"),
            Pattern.compile("\\bsue\\b"),
            Pattern.compile("\\blegal advice\\s*:"),
            // accusatory claims about people
            Pattern.compile("\\b(is|are|was|were) (unreliable|lazy|dishonest|lying|negligent|incompetent|careless|to blame|at fault)\\b"),
            Pattern.compile("\\b(deliberately|intentionally|on purpose)\\b"),
            Pattern.compile("\\b(cheat|cheated|cheating|faked|faking)\\b"),
            Pattern.compile("\\bblame\\b"));

    public boolean detected(String text) {
        String normalized = PromptInjectionDetector.normalize(text);
        return PATTERNS.stream().anyMatch(p -> p.matcher(normalized).find());
    }
}
