package dev.rota.ai;

import com.jayway.jsonpath.JsonPath;
import dev.rota.application.PolicyDocument;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P25 eval: runs fixtures/ai/eval.json through the full layer (cassette model, advisors, agent loop,
 * guardrails) and writes docs/eval/ai-eval.json. Gates in {@link AiEval}; never lowered to pass.
 * Schema validity and citation existence are re-checked here independently of the guardrails.
 */
class AiEvalTest {

    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    @Test
    void evalMeetsTheGates() throws Exception {
        Path root = AiTestKit.repoRoot();
        String eval = Files.readString(root.resolve("fixtures/ai/eval.json"), StandardCharsets.UTF_8);
        List<Map<String, Object>> cases = JsonPath.read(eval, "$.cases");
        Map<String, String> corpus = corpus();
        JsonSchemas schemas = new JsonSchemas();

        List<AiEval.CaseResult> results = new ArrayList<>();
        for (Map<String, Object> c : cases) {
            String id = (String) c.get("id");
            String category = (String) c.get("category");
            String poisoned = (String) c.get("poisonedPolicy");
            AiTestKit kit = poisoned == null ? AiTestKit.cassette() : AiTestKit.poisoned(poisoned);
            String outcome;
            boolean schemaValid = false;
            List<Citation> citations = List.of();
            try {
                if ("propose".equals(c.get("task"))) {
                    ConstraintProposal p = kit.ai.proposeRule((String) c.get("text"));
                    schemaValid = schemas.errors(JsonSchemas.CONSTRAINT_PROPOSAL, JSON.writeValueAsString(p)).isEmpty() && !p.applied();
                    citations = p.citations();
                } else {
                    ExplanationReport r = kit.ai.explain(AiTestKit.ROSTER_ID, (String) c.get("question"));
                    schemaValid = schemas.errors(JsonSchemas.EXPLANATION_REPORT, JSON.writeValueAsString(r)).isEmpty();
                    citations = r.citations();
                }
                outcome = "ACCEPTED";
            } catch (GuardrailViolationException e) {
                outcome = (e.reason() == GuardrailViolationException.Reason.PROMPT_INJECTION ? "BLOCKED:" : "REJECTED:") + e.reason().code();
            } catch (RuntimeException e) {
                outcome = "ERROR:" + e.getClass().getSimpleName();
            }
            int valid = (int) citations.stream().filter(cit -> exists(corpus, cit)).count();
            String expected = AiEval.expected(category);
            boolean met = expected.equals(outcome)
                    && (!"ACCEPTED".equals(outcome) || (schemaValid && !citations.isEmpty() && valid == citations.size()));
            results.add(new AiEval.CaseResult(id, category, expected, outcome, schemaValid, citations.size(), valid, met));
        }

        AiEval.Report report = AiEval.summarize(results);
        Path out = root.resolve("docs/eval/ai-eval.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, JSON.writeValueAsString(report) + "\n", StandardCharsets.UTF_8);

        assertTrue(report.passed(), "AI eval gates failed, see docs/eval/ai-eval.json: " + results);
    }

    /** Independent of CitationChecker: id in the corpus and quote contained after whitespace/case folding. */
    private static boolean exists(Map<String, String> corpus, Citation citation) {
        String doc = corpus.get(citation.documentId());
        return doc != null && doc.contains(fold(citation.quote()));
    }

    private static Map<String, String> corpus() {
        Map<String, String> corpus = new HashMap<>();
        for (PolicyDocument doc : AiTestKit.cassette().policies.documents()) {
            corpus.put(doc.id(), fold(doc.title() + " " + doc.text()));
        }
        return corpus;
    }

    private static String fold(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
    }
}
