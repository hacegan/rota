package dev.rota.ai;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Tools of the MCP server (profile ai, loopback only): the read-only allow-list plus submitExplanation for
 * mode mcp-host. Every call is audited; submissions pass the same guardrails as a model answer.
 * UNVERIFIED (QUESTIONS.md P25 Q4): Spring AI 2.1 still exports ToolCallbackProvider beans as MCP tools.
 */
public final class RotaMcpTools {

    private final AiService ai;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public RotaMcpTools(AiService ai) {
        this.ai = ai;
    }

    @Tool(name = "getRoster", description = "Read-only. A stored roster: assignments, empty seats with reasons, changes. PII redacted.")
    public String getRoster(@ToolParam(description = "Roster id, for example r1") String rosterId) {
        return ai.tool("getRoster", rosterId, () -> ai.tools().getRoster(rosterId));
    }

    @Tool(name = "getScoreBreakdown", description = "Read-only. Hard/medium/soft score of a roster, what each level counts, and the empty seats with the rule each employee would break.")
    public String getScoreBreakdown(@ToolParam(description = "Roster id, for example r1") String rosterId) {
        return ai.tool("getScoreBreakdown", rosterId, () -> ai.tools().getScoreBreakdown(rosterId));
    }

    @Tool(name = "searchPolicies", description = "Read-only. Semantic search over the shift and labour policies (fixtures/policies). Cite documentId and an exact quote.")
    public String searchPolicies(@ToolParam(description = "Search text, at most 200 characters") String query,
                                 @ToolParam(description = "Number of chunks, 1..20 (default 3)", required = false) Integer k) {
        return ai.tool("searchPolicies", "-", () -> ai.tools().searchPolicies(query, k == null ? 3 : k));
    }

    @Tool(name = "submitExplanation", description = "mcp-host mode: submit your explanation of a roster as JSON {summary, findings[{statement, evidence, seatId?}], citations[{documentId, quote}]}. "
            + "Checked by the app's guardrails: JSON schema, citations must quote fixtures/policies exactly, no legal advice, no accusations, no injection; PII is redacted. "
            + "Returns {accepted:true, report} or {accepted:false, reason}.")
    public String submitExplanation(@ToolParam(description = "Roster id") String rosterId,
                                    @ToolParam(description = "The planner's question") String question,
                                    @ToolParam(description = "The draft report as a JSON object string") String reportJson) {
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            ExplanationReport report = ai.submitExplanation(rosterId, question, reportJson);
            result.put("accepted", true);
            result.put("report", report);
        } catch (GuardrailViolationException e) {
            result.put("accepted", false);
            result.put("reason", e.reason().code());
        }
        return mapper.writeValueAsString(result);
    }
}
