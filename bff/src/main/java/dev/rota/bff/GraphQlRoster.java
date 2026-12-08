package dev.rota.bff;

import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.domain.TimeRange;

import java.time.ZoneId;
import java.util.List;

/**
 * The {@code Roster} type of docs/contracts/graphql/rota.graphqls; graphql-java reads the record
 * components by field name. Same values as the REST body: times as ISO-8601 offset date-times in the
 * roster's zone, enums as their names. Score levels are GraphQL {@code Int} (32-bit); the fixtures' scores
 * are far inside that range (QUESTIONS.md P22 G6).
 */
public record GraphQlRoster(String id, String fixture, String operation, String zone, Score score,
                            List<Assignment> assignments, List<UnassignedSeat> unassigned, List<Change> changes,
                            List<String> pinnedSeatIds) {

    public record Score(long hard, long medium, long soft, boolean feasible) {
    }

    public record Assignment(String seatId, String start, String end, String skill, String employeeId) {
    }

    public record UnassignedSeat(String seatId, String start, String end, String skill, List<String> reasons) {
    }

    public record Change(String seatId, String before, String after, String kind) {
    }

    public static GraphQlRoster from(Roster roster) {
        ZoneId zone = roster.zone();
        RosterPlan plan = roster.plan();
        RosterPlan.ScoreSummary score = plan.score();
        return new GraphQlRoster(
                roster.id(),
                roster.fixture(),
                roster.operation().name(),
                zone.getId(),
                new Score(score.hard(), score.medium(), score.soft(), score.feasible()),
                plan.assignments().stream()
                        .map(a -> new Assignment(a.seatId(), start(a.time(), zone), end(a.time(), zone), a.skill(),
                                a.employeeId()))
                        .toList(),
                plan.unassigned().stream()
                        .map(u -> new UnassignedSeat(u.seatId(), start(u.time(), zone), end(u.time(), zone), u.skill(),
                                u.reasons()))
                        .toList(),
                plan.changes().stream()
                        .map(c -> new Change(c.seatId(), c.before(), c.after(), c.kind().name()))
                        .toList(),
                plan.pinnedSeatIds());
    }

    private static String start(TimeRange time, ZoneId zone) {
        return time.start().atZone(zone).toOffsetDateTime().toString();
    }

    private static String end(TimeRange time, ZoneId zone) {
        return time.end().atZone(zone).toOffsetDateTime().toString();
    }
}
