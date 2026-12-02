package dev.rota.saga;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.ReplaceOptions;
import dev.rota.application.FixturePort;
import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.application.RosterRepository;
import dev.rota.application.SchedulingPort;
import dev.rota.domain.RosterAssignment;
import dev.rota.domain.RosterRepaired;
import dev.rota.messaging.EventSender;
import dev.rota.messaging.OutboxRecord;
import dev.rota.persistence.EventPayloads;
import org.bson.Document;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.combine;
import static com.mongodb.client.model.Updates.set;

/**
 * The publish-repair steps over the real adapters: fixtures, the solver (behind the bulkhead), the
 * roster store, Kafka (through the messaging EventSender, retry + circuit breaker) and the MongoDB
 * repair dossier (collection {@code repair_dossiers}, {@code _id} = saga id, retry + circuit breaker).
 */
public final class RepairSagaSteps implements PublishRepairSteps {

    public static final String DOSSIERS = "repair_dossiers";

    private final FixturePort fixtures;
    private final SchedulingPort scheduling;
    private final RosterRepository rosters;
    private final EventSender events;
    private final MongoCollection<Document> dossiers;
    private final SagaResilience resilience;
    private final Clock clock;

    public RepairSagaSteps(FixturePort fixtures, SchedulingPort scheduling, RosterRepository rosters, EventSender events,
                           MongoCollection<Document> dossiers, SagaResilience resilience, Clock clock) {
        this.fixtures = Objects.requireNonNull(fixtures, "fixtures");
        this.scheduling = Objects.requireNonNull(scheduling, "scheduling");
        this.rosters = Objects.requireNonNull(rosters, "rosters");
        this.events = Objects.requireNonNull(events, "events");
        this.dossiers = Objects.requireNonNull(dossiers, "dossiers");
        this.resilience = Objects.requireNonNull(resilience, "resilience");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public RepairInput loadDossier(String fixture) {
        return new RepairInput(fixture, fixtures.problem(fixture), fixtures.publishedRoster(fixture),
                fixtures.sickCall(fixture));
    }

    /** Publishable = no hard rule broken and every pinned seat still has its published employee. */
    @Override
    public RosterPlan validateRepair(RepairInput input) {
        RosterPlan plan = resilience.solver(() -> scheduling.repair(input.problem(), input.published(), input.sickCall()));
        if (plan.score().hard() != 0) {
            throw new IllegalStateException("repair is infeasible: hard score " + plan.score().hard());
        }
        Map<String, String> published = input.published().stream()
                .collect(Collectors.toMap(RosterAssignment::seatId, RosterAssignment::employeeId));
        Map<String, String> repaired = plan.assignments().stream()
                .collect(Collectors.toMap(RosterPlan.Assignment::seatId, RosterPlan.Assignment::employeeId));
        for (String seat : plan.pinnedSeatIds()) {
            if (!Objects.equals(published.get(seat), repaired.get(seat))) {
                throw new IllegalStateException("pinned seat " + seat + " changed: " + published.get(seat) + " -> "
                        + repaired.get(seat));
            }
        }
        return plan;
    }

    @Override
    public Roster persistReadModel(String sagaId, RepairInput input, RosterPlan plan) {
        Roster roster = new Roster(rosters.nextId(), input.fixture(), Roster.Operation.REPAIR, input.problem().zone(), plan);
        rosters.save(roster);
        RosterPlan.ScoreSummary score = plan.score();
        Document dossier = new Document("_id", sagaId)
                .append("sagaId", sagaId)
                .append("fixture", input.fixture())
                .append("rosterId", roster.id())
                .append("status", "READY")
                .append("score", new Document("hard", score.hard()).append("medium", score.medium())
                        .append("soft", score.soft()))
                .append("changes", plan.changes().stream()
                        .map(c -> new Document("seatId", c.seatId()).append("before", c.before())
                                .append("after", c.after()).append("kind", c.kind().name()))
                        .toList())
                .append("pinnedSeatIds", plan.pinnedSeatIds())
                .append("updatedAt", now().toString());
        // replace with upsert: idempotent, so a retried write cannot duplicate
        resilience.dossierWrite(() -> dossiers.replaceOne(eq("_id", sagaId), dossier, new ReplaceOptions().upsert(true)));
        return roster;
    }

    /** Same JSON and headers as the outbox relay, so P12/P13 consumers handle it like any RosterRepaired. */
    @Override
    public String emitRosterRepaired(Roster roster) {
        RosterPlan plan = roster.plan();
        RosterRepaired event = new RosterRepaired(roster.id(), roster.fixture(), plan.score().hard(),
                plan.score().medium(), plan.score().soft(), plan.unassigned().size(),
                plan.changes().stream().map(RosterPlan.Change::seatId).toList(), now());
        UUID eventId = UUID.randomUUID();
        OutboxRecord record = new OutboxRecord(eventId, event.aggregateType(), event.aggregateId(), event.eventType(),
                EventPayloads.toJson(eventId, event), event.occurredAt(), 0);
        // a retry resends the same eventId; consumers deduplicate on it (P12 processed_event)
        resilience.kafkaEmit(() -> send(record));
        return eventId.toString();
    }

    @Override
    public void markPublished(String sagaId, Roster roster) {
        resilience.dossierWrite(() -> dossiers.updateOne(eq("_id", sagaId),
                combine(set("status", "PUBLISHED"), set("updatedAt", now().toString()))));
    }

    @Override
    public void compensateReadModel(String sagaId) {
        resilience.dossierWrite(() -> dossiers.updateOne(eq("_id", sagaId),
                combine(set("status", "COMPENSATED"), set("updatedAt", now().toString()))));
    }

    private void send(OutboxRecord record) {
        try {
            events.send(record);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while sending " + record.id(), e);
        } catch (Exception e) {
            throw new IllegalStateException("Kafka emit failed for " + record.id() + ": " + e.getMessage(), e);
        }
    }

    private Instant now() {
        return clock.instant();
    }
}
