package dev.rota.ai;

import dev.rota.application.GetRoster;
import dev.rota.application.IngestKnowledge;
import dev.rota.application.PolicySource;
import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.application.RosterRepository;
import dev.rota.application.SearchKnowledge;
import dev.rota.domain.TimeRange;
import dev.rota.knowledge.PolicyFiles;
import org.springframework.ai.chat.model.ChatModel;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * Builds the AI layer exactly as AiConfiguration does (AiEngine), over the real policy corpus and cassettes,
 * a lexical test store and one in-memory eval roster. No Spring context, no Docker, no model download.
 */
final class AiTestKit {

    static final String ROSTER_ID = "r-eval";
    static final Path AUDIT = Path.of("target/ai-test-audit.jsonl");

    final AiService ai;
    final AuditLog audit;
    final PolicySource policies;

    private AiTestKit(AiMode mode, ChatModel model, String poisoned, Clock clock, int maxSteps) {
        this(mode, model, poisoned, clock, maxSteps, AiTelemetry.none());
    }

    private AiTestKit(AiMode mode, ChatModel model, String poisoned, Clock clock, int maxSteps, AiTelemetry telemetry) {
        policies = new PolicyFiles(PolicyFiles.locate(""));
        LexicalKnowledgeStore store = new LexicalKnowledgeStore(poisoned);
        new IngestKnowledge(policies, store).ingest();
        audit = new AuditLog(AUDIT, Clock.systemUTC());
        ChatModel chat = model != null ? model : CassetteChatModel.load(CassetteChatModel.locate(""));
        ai = AiEngine.create(mode, chat, new GetRoster(new OneRoster(evalRoster())), new SearchKnowledge(store), policies,
                audit, clock, Duration.ofSeconds(20), maxSteps, telemetry);
    }

    /** P26: cassette kit whose finished interaction traces go to {@code telemetry}. */
    static AiTestKit traced(String poisoned, AiTelemetry telemetry) {
        return new AiTestKit(AiMode.CASSETTE, null, poisoned, Clock.systemUTC(), AgentLoop.MAX_STEPS, telemetry);
    }

    static AiTestKit cassette() {
        return new AiTestKit(AiMode.CASSETTE, null, null, Clock.systemUTC(), AgentLoop.MAX_STEPS);
    }

    static AiTestKit poisoned(String policyText) {
        return new AiTestKit(AiMode.CASSETTE, null, policyText, Clock.systemUTC(), AgentLoop.MAX_STEPS);
    }

    static AiTestKit scripted(ChatModel model, Clock clock) {
        return new AiTestKit(AiMode.CASSETTE, model, null, clock, AgentLoop.MAX_STEPS);
    }

    static AiTestKit mcpHost() {
        return new AiTestKit(AiMode.MCP_HOST, null, null, Clock.systemUTC(), AgentLoop.MAX_STEPS);
    }

    static long auditLines() throws Exception {
        return Files.exists(AUDIT) ? Files.readAllLines(AUDIT).size() : 0;
    }

    static Path repoRoot() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve("fixtures/ai/eval.json"))) {
                return dir;
            }
        }
        throw new IllegalStateException("repository root (fixtures/ai/eval.json) not found");
    }

    /** A small solved roster: one empty cashier seat with FR8 reasons, hard 0. */
    static Roster evalRoster() {
        Instant day = Instant.parse("2026-11-23T04:00:00Z");
        TimeRange early = new TimeRange(day, day.plus(Duration.ofHours(8)));
        TimeRange late = new TimeRange(day.plus(Duration.ofHours(8)), day.plus(Duration.ofHours(16)));
        RosterPlan plan = new RosterPlan(new RosterPlan.ScoreSummary(0, -480, -1250),
                List.of(new RosterPlan.Assignment("S01#0", early, "barista", "E1"),
                        new RosterPlan.Assignment("S04#0", late, "cashier", "E2")),
                List.of(new RosterPlan.UnassignedSeat("S05#1", late, "cashier",
                        List.of("E1: lacks skill cashier", "E3: rest 9h next to S01#0 (min 11h)"))),
                List.of(), List.of());
        return new Roster(ROSTER_ID, "mini", Roster.Operation.SOLVE, ZoneId.of("Europe/Istanbul"), plan);
    }

    private record OneRoster(Roster roster) implements RosterRepository {

        @Override
        public String nextId() {
            throw new UnsupportedOperationException("read-only test repository");
        }

        @Override
        public void save(Roster r) {
            throw new UnsupportedOperationException("read-only test repository");
        }

        @Override
        public Optional<Roster> findById(String id) {
            return roster.id().equals(id) ? Optional.of(roster) : Optional.empty();
        }
    }
}
