package dev.rota.grpc;

import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.domain.TimeRange;
import dev.rota.grpc.v1.Assignment;
import dev.rota.grpc.v1.Change;
import dev.rota.grpc.v1.ChangeKind;
import dev.rota.grpc.v1.Operation;
import dev.rota.grpc.v1.Score;
import dev.rota.grpc.v1.UnassignedSeat;

import java.time.ZoneId;

/**
 * Application {@link Roster} to the {@code rota.v1.Roster} message (docs/contracts/proto/rota.proto).
 * Same values as the REST body (RosterResponse): times as ISO-8601 offset date-times in the roster's
 * zone; null skill / before / after are left unset (proto3 {@code optional}).
 */
final class GrpcRosterMapper {

    private GrpcRosterMapper() {
    }

    static dev.rota.grpc.v1.Roster toMessage(Roster roster) {
        ZoneId zone = roster.zone();
        RosterPlan plan = roster.plan();
        RosterPlan.ScoreSummary score = plan.score();
        dev.rota.grpc.v1.Roster.Builder message = dev.rota.grpc.v1.Roster.newBuilder()
                .setId(roster.id())
                .setFixture(roster.fixture())
                .setOperation(roster.operation() == Roster.Operation.SOLVE ? Operation.OPERATION_SOLVE : Operation.OPERATION_REPAIR)
                .setZone(zone.getId())
                .setScore(Score.newBuilder()
                        .setHard(score.hard())
                        .setMedium(score.medium())
                        .setSoft(score.soft())
                        .setFeasible(score.feasible()))
                .addAllPinnedSeatIds(plan.pinnedSeatIds());
        for (RosterPlan.Assignment a : plan.assignments()) {
            Assignment.Builder assignment = Assignment.newBuilder()
                    .setSeatId(a.seatId())
                    .setStart(start(a.time(), zone))
                    .setEnd(end(a.time(), zone))
                    .setEmployeeId(a.employeeId());
            if (a.skill() != null) {
                assignment.setSkill(a.skill());
            }
            message.addAssignments(assignment);
        }
        for (RosterPlan.UnassignedSeat u : plan.unassigned()) {
            UnassignedSeat.Builder seat = UnassignedSeat.newBuilder()
                    .setSeatId(u.seatId())
                    .setStart(start(u.time(), zone))
                    .setEnd(end(u.time(), zone))
                    .addAllReasons(u.reasons());
            if (u.skill() != null) {
                seat.setSkill(u.skill());
            }
            message.addUnassigned(seat);
        }
        for (RosterPlan.Change c : plan.changes()) {
            Change.Builder change = Change.newBuilder()
                    .setSeatId(c.seatId())
                    .setKind(kind(c.kind()));
            if (c.before() != null) {
                change.setBefore(c.before());
            }
            if (c.after() != null) {
                change.setAfter(c.after());
            }
            message.addChanges(change);
        }
        return message.build();
    }

    private static ChangeKind kind(RosterPlan.Change.Kind kind) {
        return switch (kind) {
            case REASSIGNED -> ChangeKind.CHANGE_KIND_REASSIGNED;
            case LEFT_EMPTY -> ChangeKind.CHANGE_KIND_LEFT_EMPTY;
            case FILLED -> ChangeKind.CHANGE_KIND_FILLED;
        };
    }

    private static String start(TimeRange time, ZoneId zone) {
        return time.start().atZone(zone).toOffsetDateTime().toString();
    }

    private static String end(TimeRange time, ZoneId zone) {
        return time.end().atZone(zone).toOffsetDateTime().toString();
    }
}
