package dev.rota.acl;

/**
 * The legacy export cannot be translated into the domain. The message names the legacy record
 * (personnelNo / slotRef) and the rule, so the HR team can fix the export.
 */
public final class LegacyTranslationException extends RuntimeException {

    public LegacyTranslationException(String message) {
        super(message);
    }

    public LegacyTranslationException(String message, Throwable cause) {
        super(message, cause);
    }
}
