package dev.rota.bootstrap;

/**
 * P28: Bean Validation limits shared by the REST controllers, mirrored in docs/contracts/openapi/rota.yaml.
 * They match what the layers behind them already enforce, so the REST boundary only rejects earlier:
 * ids follow ApiHardeningFilter's path-segment rule and AiService's rosterId rule, the text limits are
 * AiService's. A violation is 400 {@code invalid_parameter} (ApiExceptionHandler) and never reaches a use case.
 */
final class RequestConstraints {

    /** Longest fixture name accepted for the allow-list lookup (the names in use are 4-5 characters). */
    static final int FIXTURE_MAX = 32;
    /** Roster, job and saga ids: same characters and length as ApiHardeningFilter's path segments. */
    static final String ID = "[A-Za-z0-9._~-]{1,64}";
    /** AiService.MAX_QUESTION_CHARS. */
    static final int QUESTION_MAX = 500;
    /** AiService.MAX_RULE_CHARS. */
    static final int RULE_TEXT_MAX = 1000;

    private RequestConstraints() {
    }
}
