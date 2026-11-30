package dev.rota.application;

import dev.rota.domain.RosterAssignment;
import dev.rota.domain.RosterRepaired;
import dev.rota.domain.SchedulingProblem;
import dev.rota.domain.SickCall;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Use case: repair a fixture's published roster after its sick call (P05 repair), store the
 * repaired roster with its change list and emit {@link RosterRepaired}, in one {@link UnitOfWork}.
 */
public final class RepairSickCall {

    /** Fixtures a repair accepts (P06 scope): they carry published-roster.json and sick-call.json. */
    public static final Set<String> FIXTURES = Set.of("sick");

    private final FixturePort fixtures;
    private final SchedulingPort scheduling;
    private final RosterRepository rosters;
    private final UnitOfWork unitOfWork;
    private final DomainEventPort events;
    private final Clock clock;

    public RepairSickCall(FixturePort fixtures, SchedulingPort scheduling, RosterRepository rosters,
                          UnitOfWork unitOfWork, DomainEventPort events, Clock clock) {
        this.fixtures = Objects.requireNonNull(fixtures, "fixtures");
        this.scheduling = Objects.requireNonNull(scheduling, "scheduling");
        this.rosters = Objects.requireNonNull(rosters, "rosters");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.events = Objects.requireNonNull(events, "events");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** No events, no transaction: the pre-P10 behaviour (in-memory store, tests). */
    public RepairSickCall(FixturePort fixtures, SchedulingPort scheduling, RosterRepository rosters) {
        this(fixtures, scheduling, rosters, UnitOfWork.direct(), DomainEventPort.discard(), Clock.systemUTC());
    }

    public Roster repair(String fixture) {
        if (fixture == null || !FIXTURES.contains(fixture)) {
            throw new UnknownFixtureException(fixture, FIXTURES);
        }
        SchedulingProblem problem = fixtures.problem(fixture);
        List<RosterAssignment> published = fixtures.publishedRoster(fixture);
        SickCall sickCall = fixtures.sickCall(fixture);
        RosterPlan plan = scheduling.repair(problem, published, sickCall);
        Roster roster = new Roster(rosters.nextId(), fixture, Roster.Operation.REPAIR, problem.zone(), plan);
        return unitOfWork.run(() -> {
            rosters.save(roster);
            events.emit(repaired(roster));
            return roster;
        });
    }

    private RosterRepaired repaired(Roster roster) {
        RosterPlan plan = roster.plan();
        List<String> changedSeatIds = plan.changes().stream().map(RosterPlan.Change::seatId).toList();
        return new RosterRepaired(roster.id(), roster.fixture(), plan.score().hard(), plan.score().medium(),
                plan.score().soft(), plan.unassigned().size(), changedSeatIds, clock.instant());
    }
}
