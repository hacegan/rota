package dev.rota.bootstrap;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * P28: the Bean Validation constraints on the AI request bodies (AiController, profile ai), checked with a
 * plain Validator so no AI stack is needed. AiApiTest proves the same 400 through MockMvc with the profile on.
 */
class RequestBodyConstraintsTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    private static Set<String> invalidFields(Object body) {
        Set<String> fields = new TreeSet<>();
        for (ConstraintViolation<Object> violation : VALIDATOR.validate(body)) {
            fields.add(violation.getPropertyPath().toString());
        }
        return fields;
    }

    @Test
    void explainRequestLimits() {
        assertEquals(Set.of(), invalidFields(new AiController.ExplainRequest("r1", "Why are seats empty?")));
        assertEquals(Set.of("rosterId"), invalidFields(new AiController.ExplainRequest("../etc", "Why?")));
        assertEquals(Set.of("rosterId"), invalidFields(new AiController.ExplainRequest(null, "Why?")));
        assertEquals(Set.of("question"), invalidFields(new AiController.ExplainRequest("r1", " ")));
        assertEquals(Set.of("question"), invalidFields(
                new AiController.ExplainRequest("r1", "q".repeat(RequestConstraints.QUESTION_MAX + 1))));
        assertEquals(Set.of(), invalidFields(
                new AiController.ExplainRequest("r1", "q".repeat(RequestConstraints.QUESTION_MAX))));
    }

    @Test
    void proposeRuleRequestLimits() {
        assertEquals(Set.of(), invalidFields(new AiController.ProposeRuleRequest("Nobody works more than 5 nights.")));
        assertEquals(Set.of("text"), invalidFields(new AiController.ProposeRuleRequest("")));
        assertEquals(Set.of("text"), invalidFields(
                new AiController.ProposeRuleRequest("t".repeat(RequestConstraints.RULE_TEXT_MAX + 1))));
    }
}
