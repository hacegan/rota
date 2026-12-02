package dev.rota.saga;

import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Saga state in PostgreSQL (V7: saga_instance, saga_step). Each write is its own statement
 * (auto-commit): the history must survive a failure of the step it records.
 */
public final class SagaStore {

    private final JdbcTemplate jdbc;

    public SagaStore(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource, "dataSource"));
    }

    public void create(String sagaId, String sagaType, String fixture, Instant now) {
        jdbc.update("insert into saga_instance (id, saga_type, fixture, status, created_at, updated_at) "
                + "values (?, ?, ?, 'RUNNING', ?, ?)", sagaId, sagaType, fixture, utc(now), utc(now));
    }

    /** New status; a null error keeps the one already recorded. */
    void status(String sagaId, String status, String error, Instant now) {
        jdbc.update("update saga_instance set status = ?, error = coalesce(?, error), updated_at = ? where id = ?",
                status, error, utc(now), sagaId);
    }

    void attachRoster(String sagaId, String rosterId, Instant now) {
        jdbc.update("update saga_instance set roster_id = ?, updated_at = ? where id = ?", rosterId, utc(now), sagaId);
    }

    void holdPins(String sagaId, List<String> seatIds, Instant now) {
        jdbc.update("update saga_instance set pinned_seat_ids = ?, updated_at = ? where id = ?",
                String.join("\n", seatIds), utc(now), sagaId);
    }

    /** Releases the held pins (emptied, pins_released_at set) and returns the seats released. */
    List<String> releasePins(String sagaId, Instant now) {
        List<String> held = split(jdbc.queryForObject("select pinned_seat_ids from saga_instance where id = ?",
                String.class, sagaId));
        jdbc.update("update saga_instance set pinned_seat_ids = '', pins_released_at = ?, updated_at = ? where id = ?",
                utc(now), utc(now), sagaId);
        return held;
    }

    void stepStarted(String sagaId, SagaStep step, Instant now) {
        jdbc.update("insert into saga_step (saga_id, step, position, status, started_at) values (?, ?, ?, 'RUNNING', ?)",
                sagaId, step.name(), step.position(), utc(now));
    }

    void stepCompleted(String sagaId, SagaStep step, String detail, Instant now) {
        jdbc.update("update saga_step set status = 'COMPLETED', detail = ?, finished_at = ? where saga_id = ? and step = ?",
                detail, utc(now), sagaId, step.name());
    }

    void stepFailed(String sagaId, SagaStep step, String error, Instant now) {
        jdbc.update("update saga_step set status = 'FAILED', error = ?, finished_at = ? where saga_id = ? and step = ?",
                error, utc(now), sagaId, step.name());
    }

    void stepCompensated(String sagaId, SagaStep step, boolean succeeded, String text, Instant now) {
        jdbc.update("update saga_step set status = ?, compensation = ?, compensated_at = ? where saga_id = ? and step = ?",
                succeeded ? "COMPENSATED" : "COMPENSATION_FAILED", text, utc(now), sagaId, step.name());
    }

    /** Sagas that ended compensated (P16 counter rota.saga.compensations; rows are never deleted). */
    public long compensatedCount() {
        Long count = jdbc.queryForObject(
                "select count(*) from saga_instance where status in ('COMPENSATED', 'COMPENSATION_FAILED')", Long.class);
        return count == null ? 0 : count;
    }

    public Optional<SagaView> find(String sagaId) {
        List<SagaView.Step> steps = jdbc.query("select * from saga_step where saga_id = ? order by position",
                (rs, row) -> new SagaView.Step(rs.getString("step"), rs.getString("status"), rs.getString("detail"),
                        rs.getString("error"), rs.getString("compensation"),
                        text(rs.getObject("started_at", OffsetDateTime.class)),
                        text(rs.getObject("finished_at", OffsetDateTime.class)),
                        text(rs.getObject("compensated_at", OffsetDateTime.class))),
                sagaId);
        return jdbc.query("select * from saga_instance where id = ?",
                (rs, row) -> new SagaView(rs.getString("id"), rs.getString("saga_type"), rs.getString("fixture"),
                        rs.getString("status"), rs.getString("roster_id"), split(rs.getString("pinned_seat_ids")),
                        text(rs.getObject("pins_released_at", OffsetDateTime.class)), rs.getString("error"),
                        text(rs.getObject("created_at", OffsetDateTime.class)),
                        text(rs.getObject("updated_at", OffsetDateTime.class)), steps),
                sagaId).stream().findFirst();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static String text(OffsetDateTime time) {
        return time == null ? null : time.toInstant().toString();
    }

    private static List<String> split(String lines) {
        return lines == null || lines.isEmpty() ? List.of() : Arrays.asList(lines.split("\n"));
    }
}
