package dev.rota.jobs;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.ReturnDocument;
import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import org.bson.Document;
import org.bson.json.JsonMode;
import org.bson.json.JsonWriterSettings;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Optional;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.lt;
import static com.mongodb.client.model.Updates.combine;
import static com.mongodb.client.model.Updates.inc;
import static com.mongodb.client.model.Updates.set;
import static com.mongodb.client.model.Updates.unset;

/**
 * Job dossiers in MongoDB, collection {@code jobs}, one document per job, {@code _id} = job id.
 * Fields: jobId, fixture, operation, status, attempts, createdAt, startedAt, finishedAt, error and,
 * once succeeded, rosterId, zone, score, assignments, unassigned, changes (same shapes as the
 * rota.yaml Roster schema). Times are ISO-8601 strings, so the JSON needs no Mongo date types.
 */
public final class JobStore {

    public static final String COLLECTION = "jobs";
    public static final String QUEUED = "QUEUED";
    public static final String RUNNING = "RUNNING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String FAILED = "FAILED";

    private static final JsonWriterSettings JSON = JsonWriterSettings.builder().outputMode(JsonMode.RELAXED).build();

    private final MongoCollection<Document> jobs;

    public JobStore(MongoCollection<Document> jobs) {
        this.jobs = Objects.requireNonNull(jobs, "jobs");
    }

    public void create(String jobId, String fixture, Roster.Operation operation, Instant now) {
        jobs.insertOne(new Document("_id", jobId)
                .append("jobId", jobId)
                .append("fixture", fixture)
                .append("operation", operation.name())
                .append("status", QUEUED)
                .append("attempts", 0)
                .append("createdAt", now.toString()));
    }

    /**
     * Atomically moves a QUEUED job with attempts left to RUNNING and counts the attempt. Returns the
     * job after the update, or null when there is nothing to do: unknown id, already running, already
     * finished, or out of attempts. This is what makes a duplicate delivery a no-op.
     */
    Document claim(String jobId, Instant now, int maxAttempts) {
        return jobs.findOneAndUpdate(
                and(eq("_id", jobId), eq("status", QUEUED), lt("attempts", maxAttempts)),
                combine(set("status", RUNNING), set("startedAt", now.toString()), inc("attempts", 1)),
                new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
    }

    void succeed(String jobId, Roster roster, Instant now) {
        ZoneId zone = roster.zone();
        RosterPlan plan = roster.plan();
        RosterPlan.ScoreSummary score = plan.score();
        jobs.updateOne(eq("_id", jobId), combine(
                set("status", SUCCEEDED),
                set("finishedAt", now.toString()),
                unset("error"),
                set("rosterId", roster.id()),
                set("zone", zone.getId()),
                set("score", new Document("hard", score.hard()).append("medium", score.medium())
                        .append("soft", score.soft()).append("feasible", score.feasible())),
                set("assignments", plan.assignments().stream()
                        .map(a -> new Document("seatId", a.seatId())
                                .append("start", time(a.time().start(), zone)).append("end", time(a.time().end(), zone))
                                .append("skill", a.skill()).append("employeeId", a.employeeId()))
                        .toList()),
                set("unassigned", plan.unassigned().stream()
                        .map(u -> new Document("seatId", u.seatId())
                                .append("start", time(u.time().start(), zone)).append("end", time(u.time().end(), zone))
                                .append("skill", u.skill()).append("reasons", u.reasons()))
                        .toList()),
                set("changes", plan.changes().stream()
                        .map(c -> new Document("seatId", c.seatId()).append("before", c.before())
                                .append("after", c.after()).append("kind", c.kind().name()))
                        .toList())));
    }

    /** A failed attempt with attempts left: back to QUEUED, so the redelivered message can claim it. */
    void release(String jobId, String error) {
        jobs.updateOne(eq("_id", jobId), combine(set("status", QUEUED), set("error", error)));
    }

    void fail(String jobId, String error, Instant now) {
        jobs.updateOne(eq("_id", jobId), combine(set("status", FAILED), set("error", error),
                set("finishedAt", now.toString())));
    }

    public Optional<Document> find(String jobId) {
        return Optional.ofNullable(jobs.find(eq("_id", jobId)).first());
    }

    /** The dossier as JSON without {@code _id} (jobId carries the same value). */
    public Optional<String> json(String jobId) {
        return Optional.ofNullable(jobs.find(eq("_id", jobId)).projection(Projections.excludeId()).first())
                .map(document -> document.toJson(JSON));
    }

    /** Same form as the Roster API: offset date-time in the roster's zone, e.g. 2026-11-23T07:00+03:00. */
    static String time(Instant instant, ZoneId zone) {
        return instant.atZone(zone).toOffsetDateTime().toString();
    }
}
