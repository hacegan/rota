package dev.rota.bootstrap;

import dev.rota.ai.AiService;
import dev.rota.ai.AiTrace;
import dev.rota.ai.ConstraintProposal;
import dev.rota.ai.ExplanationReport;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * P25 (profile {@code ai}; rota.yaml {@code explainRoster}, {@code proposeRule}; ADR 0013). No external
 * model: answers come from the cassette and pass the guardrails, or the request fails closed
 * (422 ai_guardrail_blocked). A proposal is never applied.
 */
@RestController
@Profile("ai")
@RequestMapping("/api/ai")
public class AiController {

    private final AiService ai;

    public AiController(AiService ai) {
        this.ai = ai;
    }

    /** P26: the trace id of this interaction; under profile llmobs the trace is found in Langfuse by it. */
    public static final String TRACE_HEADER = "X-Rota-Trace-Id";

    @PostMapping("/explain")
    public ResponseEntity<ExplanationReport> explain(@Valid @RequestBody ExplainRequest body) {
        String traceId = AiTrace.newId();
        return ResponseEntity.ok().header(TRACE_HEADER, traceId).body(ai.explain(body.rosterId(), body.question(), traceId));
    }

    @PostMapping("/propose-rule")
    public ResponseEntity<ConstraintProposal> proposeRule(@Valid @RequestBody ProposeRuleRequest body) {
        String traceId = AiTrace.newId();
        return ResponseEntity.ok().header(TRACE_HEADER, traceId).body(ai.proposeRule(body.text(), traceId));
    }

    /** P28: the same limits AiService enforces (and rota.yaml declares), checked at the REST boundary first. */
    public record ExplainRequest(
            @NotBlank @Pattern(regexp = RequestConstraints.ID) String rosterId,
            @NotBlank @Size(max = RequestConstraints.QUESTION_MAX) String question) {
    }

    public record ProposeRuleRequest(@NotBlank @Size(max = RequestConstraints.RULE_TEXT_MAX) String text) {
    }
}
