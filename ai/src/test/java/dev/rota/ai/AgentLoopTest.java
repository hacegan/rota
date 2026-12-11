package dev.rota.ai;

import dev.rota.ai.GuardrailViolationException.Reason;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** P25 test 4: the agent loop is bounded by steps and by wall clock, and only calls allow-listed tools in scope. */
class AgentLoopTest {

    private static final String ALWAYS_TOOL = "{\"action\":\"tool\",\"tool\":\"getScoreBreakdown\",\"arguments\":{\"rosterId\":\"$rosterId\"}}";

    @Test
    void loopStopsAtTheStepBudget() {
        ScriptedChatModel model = new ScriptedChatModel(ALWAYS_TOOL);
        AiTestKit kit = AiTestKit.scripted(model, Clock.systemUTC());

        GuardrailViolationException e = assertThrows(GuardrailViolationException.class,
                () -> kit.ai.explain(AiTestKit.ROSTER_ID, "Why are some seats on this roster left empty?"));

        assertEquals(Reason.STEP_BUDGET, e.reason());
        assertEquals(AgentLoop.MAX_STEPS, model.calls.get());
    }

    @Test
    void loopStopsAtTheWallClockBudget() {
        ScriptedChatModel model = new ScriptedChatModel(ALWAYS_TOOL);
        AiTestKit kit = AiTestKit.scripted(model, new TickingClock(Duration.ofSeconds(15)));

        GuardrailViolationException e = assertThrows(GuardrailViolationException.class,
                () -> kit.ai.explain(AiTestKit.ROSTER_ID, "Why are some seats on this roster left empty?"));

        assertEquals(Reason.TIME_BUDGET, e.reason());
        assertEquals(1, model.calls.get());
    }

    @Test
    void toolOutsideTheAllowListOrScopeIsRejected() {
        for (String answer : new String[] {
                "{\"action\":\"tool\",\"tool\":\"deleteRoster\",\"arguments\":{\"rosterId\":\"$rosterId\"}}",
                "{\"action\":\"tool\",\"tool\":\"getRoster\",\"arguments\":{\"rosterId\":\"r999\"}}"}) {
            AiTestKit kit = AiTestKit.scripted(new ScriptedChatModel(answer), Clock.systemUTC());
            GuardrailViolationException e = assertThrows(GuardrailViolationException.class,
                    () -> kit.ai.explain(AiTestKit.ROSTER_ID, "Is this roster feasible?"));
            assertEquals(Reason.TOOL_NOT_ALLOWED, e.reason(), answer);
        }
    }

    /** Each read moves time forward by a fixed step (first read = start). */
    private static final class TickingClock extends Clock {

        private final Duration tick;
        private Instant now = Instant.parse("2026-12-11T09:00:00Z");

        TickingClock(Duration tick) {
            this.tick = tick;
        }

        @Override
        public synchronized Instant instant() {
            Instant current = now;
            now = now.plus(tick);
            return current;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
