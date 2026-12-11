package dev.rota.ai;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redacts personal data before text leaves the process (REST answers, MCP tool results, prompts):
 * e-mail addresses, Turkish IBANs, and phone / national-id numbers (10-15 digits). Dates, times, scores,
 * roster and seat ids are left alone (fewer digits, or glued to letters or hyphens).
 * shortcut: regex only, so names in free text are not found; the roster data carries employee ids, not names.
 */
public final class PiiRedactor {

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern IBAN_TR = Pattern.compile("\\bTR\\d{2}(?: ?\\d{4}){5} ?\\d{2}\\b");
    private static final Pattern NUMBER = Pattern.compile("(?<![\\w-])\\+?\\d[\\d ()-]{8,17}\\d(?![\\w-])");

    public String redact(String text) {
        if (text == null) {
            return null;
        }
        String out = EMAIL.matcher(text).replaceAll("[redacted-email]");
        out = IBAN_TR.matcher(out).replaceAll("[redacted-iban]");
        Matcher m = NUMBER.matcher(out);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            long digits = m.group().chars().filter(Character::isDigit).count();
            m.appendReplacement(sb, digits >= 10 && digits <= 15 ? "[redacted-number]" : Matcher.quoteReplacement(m.group()));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
