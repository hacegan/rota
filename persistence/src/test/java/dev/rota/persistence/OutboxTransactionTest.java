package dev.rota.persistence;

import dev.rota.application.FixturePort;
import dev.rota.application.RepairSickCall;
import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.application.SchedulingPort;
import dev.rota.application.SolveRoster;
import dev.rota.domain.RosterAssignment;
import dev.rota.domain.RosterSolved;
import dev.rota.domain.SchedulingProblem;
import dev.rota.domain.SickCall;
import dev.rota.domain.TimeRange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P10 test 1: a solved roster and its outbox row are written in the same transaction; a failure
 * after the roster write rolls back both; the writer refuses to run outside a transaction.
 * Real PostgreSQL (Testcontainers), Flyway V1-V5, profiles postgres + events.
 */
@SpringJUnitConfig(PersistenceConfiguration.class)
@ActiveProfiles({"postgres", "events"})
class OutboxTransactionTest {

    /** Must match VERSIONS.md and platform/compose/postgres.yml (checked by verify_p09/p10). */
    static final String POSTGRES_IMAGE = "postgres:19.0";

    @SuppressWarnings("resource") // stopped by Testcontainers' Ryuk when the test JVM ends
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse(POSTGRES_IMAGE))
            .withEnv("POSTGRES_DB", "rota_outbox_test")
            .withEnv("POSTGRES_USER", "rota")
            .withEnv("POSTGRES_PASSWORD", "rota-test-only")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("rota.datasource.url", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/rota_outbox_test");
        registry.add("rota.datasource.username", () -> "rota");
        registry.add("rota.datasource.password", () -> "rota-test-only");
    }

    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
    private static final TimeRange SLOT = new TimeRange(Instant.parse("2026-11-23T05:00:00Z"),
            Instant.parse("2026-11-23T11:00:00Z"));

    @Autowired
    private PostgresRosterRepository rosters;

    @Autowired
    private TransactionalUnitOfWork unitOfWork;

    @Autowired
    private OutboxEventWriter outbox;

    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanOutbox() {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.update("delete from outbox");
    }

    @Test
    void solveWritesRosterAndOutboxRowTogether() {
        SolveRoster solve = new SolveRoster(fixtures(), scheduling(), rosters, unitOfWork, outbox, Clock.systemUTC());

        Roster roster = solve.solve("mini");

        assertTrue(rosters.findById(roster.id()).isPresent());
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select aggregate_type, aggregate_id, event_type, published_at, attempts, "
                        + "payload->>'rosterId' as roster_id, payload->>'assignedSeats' as assigned, "
                        + "payload->>'eventId' = id::text as id_matches from outbox");
        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        assertEquals("Roster", row.get("aggregate_type"));
        assertEquals(roster.id(), row.get("aggregate_id"));
        assertEquals("RosterSolved", row.get("event_type"));
        assertNull(row.get("published_at"));
        assertEquals(0, ((Number) row.get("attempts")).intValue());
        assertEquals(roster.id(), row.get("roster_id"));
        assertEquals("1", row.get("assigned"));
        assertEquals(Boolean.TRUE, row.get("id_matches"));
    }

    @Test
    void repairWritesChangedSeatsIntoThePayload() {
        RepairSickCall repair = new RepairSickCall(fixtures(), scheduling(), rosters, unitOfWork, outbox,
                Clock.systemUTC());

        Roster roster = repair.repair("sick");

        String changed = jdbc.queryForObject(
                "select payload->'changedSeatIds'->>0 from outbox where aggregate_id = ? and event_type = 'RosterRepaired'",
                String.class, roster.id());
        assertEquals("S06#0", changed);
    }

    @Test
    void failureAfterTheRosterWriteRollsBackBoth() {
        String id = rosters.nextId();
        Roster roster = new Roster(id, "mini", Roster.Operation.SOLVE, ZONE, scheduling().solve(null));

        assertThrows(IllegalStateException.class, () -> unitOfWork.run(() -> {
            rosters.save(roster);
            outbox.emit(new RosterSolved(id, "mini", 0, 0, 0, 1, 0, Instant.now()));
            throw new IllegalStateException("crash after both writes, before commit");
        }));

        assertTrue(rosters.findById(id).isEmpty(), "roster must be rolled back");
        assertEquals(0, jdbc.queryForObject("select count(*) from outbox where aggregate_id = ?", Integer.class, id));
    }

    @Test
    void writerRefusesToRunOutsideATransaction() {
        assertThrows(IllegalStateException.class,
                () -> outbox.emit(new RosterSolved("r-x", "mini", 0, 0, 0, 0, 0, Instant.now())));
        assertEquals(0, jdbc.queryForObject("select count(*) from outbox", Integer.class));
    }

    private static FixturePort fixtures() {
        return new FixturePort() {
            @Override
            public SchedulingProblem problem(String fixture) {
                return new SchedulingProblem(ZONE, List.of(), List.of());
            }

            @Override
            public List<RosterAssignment> publishedRoster(String fixture) {
                return List.of(new RosterAssignment("S06", 0, "E2"));
            }

            @Override
            public SickCall sickCall(String fixture) {
                return new SickCall("E2", SLOT, SLOT.start());
            }
        };
    }

    private static SchedulingPort scheduling() {
        return new SchedulingPort() {
            @Override
            public RosterPlan solve(SchedulingProblem problem) {
                return new RosterPlan(new RosterPlan.ScoreSummary(0, 0, -5),
                        List.of(new RosterPlan.Assignment("S01#0", SLOT, "barista", "E1")),
                        List.of(), List.of(), List.of());
            }

            @Override
            public RosterPlan repair(SchedulingProblem problem, List<RosterAssignment> published, SickCall sickCall) {
                return new RosterPlan(new RosterPlan.ScoreSummary(0, 0, -1000),
                        List.of(new RosterPlan.Assignment("S06#0", SLOT, "cashier", "E3")), List.of(),
                        List.of(new RosterPlan.Change("S06#0", "E2", "E3", RosterPlan.Change.Kind.REASSIGNED)),
                        List.of());
            }
        };
    }
}
