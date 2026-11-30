package dev.rota.application;

import dev.rota.domain.RosterSolved;
import dev.rota.domain.SchedulingProblem;

import java.time.Clock;
import java.util.Objects;
import java.util.Set;

/**
 * Use case: solve a fixture from scratch, store the roster and emit {@link RosterSolved}. The
 * store and the event happen in one {@link UnitOfWork} (P10 transactional outbox).
 */
public final class SolveRoster {

    /** Fixtures a solve accepts (P06 scope). */
    public static final Set<String> FIXTURES = Set.of("mini", "tight");

    private final FixturePort fixtures;
    private final SchedulingPort scheduling;
    private final RosterRepository rosters;
    private final UnitOfWork unitOfWork;
    private final DomainEventPort events;
    private final Clock clock;

    public SolveRoster(FixturePort fixtures, SchedulingPort scheduling, RosterRepository rosters,
                       UnitOfWork unitOfWork, DomainEventPort events, Clock clock) {
        this.fixtures = Objects.requireNonNull(fixtures, "fixtures");
        this.scheduling = Objects.requireNonNull(scheduling, "scheduling");
        this.rosters = Objects.requireNonNull(rosters, "rosters");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.events = Objects.requireNonNull(events, "events");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** No events, no transaction: the pre-P10 behaviour (in-memory store, tests). */
    public SolveRoster(FixturePort fixtures, SchedulingPort scheduling, RosterRepository rosters) {
        this(fixtures, scheduling, rosters, UnitOfWork.direct(), DomainEventPort.discard(), Clock.systemUTC());
    }

    public Roster solve(String fixture) {
        if (fixture == null || !FIXTURES.contains(fixture)) {
            throw new UnknownFixtureException(fixture, FIXTURES);
        }
        SchedulingProblem problem = fixtures.problem(fixture);
        RosterPlan plan = scheduling.solve(problem);
        Roster roster = new Roster(rosters.nextId(), fixture, Roster.Operation.SOLVE, problem.zone(), plan);
        return unitOfWork.run(() -> {
            rosters.save(roster);
            events.emit(solved(roster));
            return roster;
        });
    }

    private RosterSolved solved(Roster roster) {
        RosterPlan plan = roster.plan();
        return new RosterSolved(roster.id(), roster.fixture(), plan.score().hard(), plan.score().medium(),
                plan.score().soft(), plan.assignments().size(), plan.unassigned().size(), clock.instant());
    }
}
