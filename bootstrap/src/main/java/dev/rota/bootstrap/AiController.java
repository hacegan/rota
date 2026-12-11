package dev.rota.bootstrap;

import dev.rota.ai.AiService;
import dev.rota.ai.ConstraintProposal;
import dev.rota.ai.ExplanationReport;
import org.springframework.context.annotation.Profile;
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

    @PostMapping("/explain")
    public ExplanationReport explain(@RequestBody ExplainRequest body) {
        return ai.explain(body.rosterId(), body.question());
    }

    @PostMapping("/propose-rule")
    public ConstraintProposal proposeRule(@RequestBody ProposeRuleRequest body) {
        return ai.proposeRule(body.text());
    }

    public record ExplainRequest(String rosterId, String question) {
    }

    public record ProposeRuleRequest(String text) {
    }
}
