package dev.rota.ai;

import dev.rota.ai.GuardrailViolationException.Reason;
import dev.rota.application.GetRoster;
import dev.rota.application.InvalidKnowledgeQueryException;
import dev.rota.application.KnowledgeHit;
import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.application.SearchKnowledge;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The read-only tool allow-list (P25): getRoster, getScoreBreakdown, searchPolicies. Used by the agent loop
 * and exposed over MCP. Results are JSON, PII-redacted; policy text is scanned for injection first.
 * Nothing here writes: the tools only call GetRoster and SearchKnowledge.
 */
public final class ReadOnlyTools {

    public static final Set<String> ALLOW_LIST = Set.of("getRoster", "getScoreBreakdown", "searchPolicies");
    /** Placeholder for the roster the request is about; a tool call may not read another roster. */
    public static final String SCOPE = "$rosterId";

    /** Score levels of RotaConstraintProvider (H = hard, M = medium, S = soft). */
    static final Map<String, String> LEVELS = levels();

    private final GetRoster getRoster;
    private final SearchKnowledge search;
    private final Guardrails guardrails;
    private final JsonMapper mapper;

    ReadOnlyTools(GetRoster getRoster, SearchKnowledge search, Guardrails guardrails, JsonMapper mapper) {
        this.getRoster = getRoster;
        this.search = search;
        this.guardrails = guardrails;
        this.mapper = mapper;
    }

    public String getRoster(String rosterId) {
        Roster roster = getRoster.get(AiService.rosterId(rosterId));
        RosterPlan plan = roster.plan();
        return json(new RosterView(roster.id(), roster.fixture(), roster.operation().name(), roster.zone().getId(),
                score(plan), plan.assignments().stream().map(a -> new SeatView(a.seatId(), a.skill(), a.employeeId(),
                        a.time().start().toString(), a.time().end().toString())).toList(),
                emptySeats(plan), plan.changes().stream().map(c -> new ChangeView(c.seatId(), c.before(), c.after(),
                        c.kind().name())).toList()));
    }

    /**
     * Score levels and their sources. shortcut: per-constraint match totals are not stored with a roster
     * (RosterPlan keeps level totals and FR8 reasons per empty seat); add Timefold score analysis to the
     * plan when an explanation needs them.
     */
    public String getScoreBreakdown(String rosterId) {
        Roster roster = getRoster.get(AiService.rosterId(rosterId));
        RosterPlan plan = roster.plan();
        return json(new ScoreBreakdown(roster.id(), score(plan), plan.assignments().size(), plan.unassigned().size(),
                plan.changes().size(), LEVELS, emptySeats(plan),
                "medium = minutes of empty seats (M6); empty seats list the hard rule each employee would break"));
    }

    public String searchPolicies(String query, int k) {
        List<KnowledgeHit> hits;
        try {
            hits = search.search(query, k);
        } catch (InvalidKnowledgeQueryException e) {
            throw new AiRequestException(e.getMessage());
        }
        for (KnowledgeHit hit : hits) {
            guardrails.checkInput(hit.title() + "\n" + hit.text(), "retrieved policy " + hit.documentId());
        }
        return json(hits.stream().map(h -> new PolicyHitView(h.documentId(), h.title(), h.chunkId(), h.score(), h.text())).toList());
    }

    /** Agent loop entry: allow-list and roster scope enforced here (fail closed). */
    String invoke(String tool, Map<String, Object> arguments, String scopeRosterId) {
        if (tool == null || !ALLOW_LIST.contains(tool)) {
            throw new GuardrailViolationException(Reason.TOOL_NOT_ALLOWED, "tool not in allow-list");
        }
        return switch (tool) {
            case "getRoster" -> getRoster(scoped(arguments, scopeRosterId));
            case "getScoreBreakdown" -> getScoreBreakdown(scoped(arguments, scopeRosterId));
            default -> searchPolicies(String.valueOf(arguments.getOrDefault("query", "")), k(arguments.get("k")));
        };
    }

    private static String scoped(Map<String, Object> arguments, String scope) {
        Object value = arguments.get("rosterId");
        String id = value == null || SCOPE.equals(value) ? scope : value.toString();
        if (!id.equals(scope)) {
            throw new GuardrailViolationException(Reason.TOOL_NOT_ALLOWED, "roster outside the request scope");
        }
        return id;
    }

    private static int k(Object value) {
        if (value == null) {
            return 3;
        }
        try {
            return Integer.parseInt(value.toString().strip());
        } catch (NumberFormatException e) {
            throw new GuardrailViolationException(Reason.SCHEMA_INVALID, "searchPolicies k");
        }
    }

    private String json(Object value) {
        return guardrails.redact(mapper.writeValueAsString(value));
    }

    private static ScoreView score(RosterPlan plan) {
        return new ScoreView(plan.score().hard(), plan.score().medium(), plan.score().soft(), plan.score().feasible());
    }

    private static List<EmptySeatView> emptySeats(RosterPlan plan) {
        return plan.unassigned().stream().map(u -> new EmptySeatView(u.seatId(), u.skill(), u.time().start().toString(),
                u.time().end().toString(), u.reasons().stream().limit(8).toList())).toList();
    }

    private static Map<String, String> levels() {
        Map<String, String> levels = new LinkedHashMap<>();
        levels.put("hard", "H1 qualification, H2 availability, H3 no overlap, H4 rest (11h), H5 max hours per week; 0 = feasible");
        levels.put("medium", "M6 coverage: penalty per minute of an empty seat");
        levels.put("soft", "S1 preferences, S2n night fairness, S2w weekend fairness, S3 stability, S4 contract hours");
        return Map.copyOf(levels);
    }

    public record ScoreView(long hard, long medium, long soft, boolean feasible) {
    }

    public record SeatView(String seatId, String skill, String employeeId, String start, String end) {
    }

    public record EmptySeatView(String seatId, String skill, String start, String end, List<String> reasons) {
    }

    public record ChangeView(String seatId, String before, String after, String kind) {
    }

    public record RosterView(String rosterId, String fixture, String operation, String zone, ScoreView score,
                             List<SeatView> assignments, List<EmptySeatView> unassigned, List<ChangeView> changes) {
    }

    public record ScoreBreakdown(String rosterId, ScoreView score, int assignedSeats, int unassignedSeats, int changes,
                                 Map<String, String> levels, List<EmptySeatView> unassigned, String note) {
    }

    public record PolicyHitView(String documentId, String title, String chunkId, double score, String text) {
    }
}
