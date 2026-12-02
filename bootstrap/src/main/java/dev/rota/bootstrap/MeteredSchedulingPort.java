package dev.rota.bootstrap;

import dev.rota.application.RosterPlan;
import dev.rota.application.SchedulingPort;
import dev.rota.domain.RosterAssignment;
import dev.rota.domain.SchedulingProblem;
import dev.rota.domain.SickCall;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * P16 (profile {@code obs}): {@link SchedulingPort} decorator that measures every solver run. Only
 * measures; the plan is passed through unchanged.
 * <ul>
 *   <li>{@code rota.solve.duration}, {@code rota.repair.duration}: timers with a percentile histogram
 *       and an exact 35 s bucket (the latency SLO, docs/obs/SLO.md);</li>
 *   <li>{@code rota.roster.unassigned.seats{operation}}: empty seats of the latest plan.</li>
 * </ul>
 * Logs one line per run, on the caller's thread, so the line carries the request's traceId.
 */
public final class MeteredSchedulingPort implements SchedulingPort {

    private static final Logger LOG = LoggerFactory.getLogger(MeteredSchedulingPort.class);

    private final SchedulingPort delegate;
    private final MeterRegistry registry;
    private final Timer solveTimer;
    private final Timer repairTimer;
    private final AtomicInteger solveUnassigned;
    private final AtomicInteger repairUnassigned;

    public MeteredSchedulingPort(SchedulingPort delegate, MeterRegistry registry) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.solveTimer = timer("rota.solve.duration", "Solver run time of a full solve");
        this.repairTimer = timer("rota.repair.duration", "Solver run time of a sick-call repair");
        this.solveUnassigned = registry.gauge("rota.roster.unassigned.seats", Tags.of("operation", "solve"),
                new AtomicInteger());
        this.repairUnassigned = registry.gauge("rota.roster.unassigned.seats", Tags.of("operation", "repair"),
                new AtomicInteger());
    }

    @Override
    public RosterPlan solve(SchedulingProblem problem) {
        Timer.Sample sample = Timer.start(registry);
        RosterPlan plan;
        try {
            plan = delegate.solve(problem);
        } finally {
            long nanos = sample.stop(solveTimer);
            LOG.info("solve finished in {} ms", TimeUnit.NANOSECONDS.toMillis(nanos));
        }
        solveUnassigned.set(plan.unassigned().size());
        LOG.info("solve result: hard {}, unassigned seats {}", plan.score().hard(), plan.unassigned().size());
        return plan;
    }

    @Override
    public RosterPlan repair(SchedulingProblem problem, List<RosterAssignment> published, SickCall sickCall) {
        Timer.Sample sample = Timer.start(registry);
        RosterPlan plan;
        try {
            plan = delegate.repair(problem, published, sickCall);
        } finally {
            long nanos = sample.stop(repairTimer);
            LOG.info("repair finished in {} ms", TimeUnit.NANOSECONDS.toMillis(nanos));
        }
        repairUnassigned.set(plan.unassigned().size());
        LOG.info("repair result: hard {}, unassigned seats {}, changes {}", plan.score().hard(),
                plan.unassigned().size(), plan.changes().size());
        return plan;
    }

    private Timer timer(String name, String description) {
        return Timer.builder(name)
                .description(description)
                .publishPercentileHistogram()
                .serviceLevelObjectives(Duration.ofSeconds(35))
                .maximumExpectedValue(Duration.ofMinutes(2))
                .register(registry);
    }
}
