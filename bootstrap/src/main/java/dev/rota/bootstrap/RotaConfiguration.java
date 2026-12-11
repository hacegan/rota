package dev.rota.bootstrap;

import dev.rota.application.ArtifactStore;
import dev.rota.application.DomainEventPort;
import dev.rota.application.DownloadArtifact;
import dev.rota.application.ExportRoster;
import dev.rota.application.FixturePort;
import dev.rota.application.GetRoster;
import dev.rota.application.RepairSickCall;
import dev.rota.application.RosterRepository;
import dev.rota.application.SchedulingPort;
import dev.rota.application.SolveRoster;
import dev.rota.application.SolverPool;
import dev.rota.application.UnitOfWork;
import dev.rota.ai.AiConfiguration;
import dev.rota.aws.AwsConfiguration;
import dev.rota.bff.BffConfiguration;
import dev.rota.grpc.GrpcConfiguration;
import dev.rota.knowledge.KnowledgeConfiguration;
import dev.rota.jobs.JobsConfiguration;
import dev.rota.messaging.MessagingConfiguration;
import dev.rota.persistence.PersistenceConfiguration;
import dev.rota.projection.ProjectionConfiguration;
import dev.rota.saga.SagaConfiguration;
import dev.rota.search.SearchConfiguration;
import dev.rota.solver.RosterRepairer;
import dev.rota.solver.RosterSolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;

/**
 * Wires the pure-Java use cases to their adapters. Spring stays in this module: application and
 * domain classes are plain constructors, no annotations.
 *
 * <p>Profiles:
 * <ul>
 *   <li>default: {@link InMemoryRosterRepository}, {@link UnitOfWork#direct()}, events discarded
 *       (P06-P08 behaviour, E2E).</li>
 *   <li>{@code postgres}: PostgreSQL adapter + one transaction per use-case write
 *       ({@link PersistenceConfiguration}); events still discarded.</li>
 *   <li>{@code postgres,events}: additionally, RosterSolved / RosterRepaired are written to the
 *       outbox table in the same transaction as the roster, and the relay publishes them to Kafka
 *       ({@link MessagingConfiguration}, ADR 0002).</li>
 *   <li>{@code events} without {@code postgres}: refused at startup (the outbox lives in PostgreSQL).</li>
 *   <li>{@code postgres,projection} (P12): CQRS read side, independent of {@code events}: consumes the
 *       routed topics into read_roster (idempotent), Redis cache, GET /api/read/rosters/{id}
 *       ({@link ProjectionConfiguration}, {@link ReadRosterController}).</li>
 *   <li>{@code projection} without {@code postgres}: refused at startup (read_roster lives in PostgreSQL).</li>
 *   <li>{@code postgres,search} (P13): Elasticsearch search projection with its own consumer group;
 *       GET /api/search/rosters, POST /api/search/reindex ({@link SearchConfiguration},
 *       {@link SearchController}). {@code search} without {@code postgres}: refused at startup.</li>
 *   <li>{@code jobs} (P14): async solve/repair jobs over RabbitMQ with a MongoDB dossier, retry and DLQ;
 *       POST /api/jobs/solve|repair, GET /api/jobs/{id}, GET /api/jobs/dlq ({@link JobsConfiguration},
 *       {@link JobsController}). Works with or without {@code postgres}.</li>
 *   <li>{@code postgres,events,saga} (P15): publish-repair saga with compensation and Resilience4j;
 *       POST /api/sagas/publish-repair, GET /api/sagas/{id} ({@link SagaConfiguration},
 *       {@link SagaController}). {@code saga} without {@code postgres} or {@code events}: refused at startup.</li>
 *   <li>{@code grpc} (P22): internal gRPC SolverService (Solve, Repair) on 127.0.0.1:9090
 *       ({@link GrpcConfiguration}, docs/contracts/proto/rota.proto). Combines with any storage profile.</li>
 *   <li>{@code bff} (P22): GraphQL BFF on /graphql plus GraphiQL ({@link BffConfiguration},
 *       docs/contracts/graphql/rota.graphqls). Combines with any storage profile.</li>
 *   <li>{@code aws} (P23): roster dossier export to S3 on LocalStack (no real AWS, ADR 0010):
 *       POST /api/rosters/{id}/export, GET /api/artifacts/{id}/download ({@link AwsConfiguration},
 *       {@link ArtifactController}). Combines with any storage profile. Default S3 since P24: MinIO
 *       (ADR 0011); LocalStack only with the extra profile {@code localstack}.</li>
 *   <li>{@code rag} (P24): policy knowledge base, pgvector on 127.0.0.1:5433 + local ONNX embeddings
 *       (ADR 0012): POST /api/knowledge/ingest, GET /api/knowledge/search ({@link KnowledgeConfiguration},
 *       {@link KnowledgeController}). Combines with any storage profile.</li>
 *   <li>{@code ai} (P25): Spring AI layer without an external model (ADR 0013): POST /api/ai/explain,
 *       POST /api/ai/propose-rule, MCP server on /mcp for loopback clients ({@link AiConfiguration},
 *       {@link AiController}, {@link McpLoopbackFilter}). Profile group: {@code ai} also activates {@code rag}.</li>
 *   <li>{@code resilience} (P27): bounded platform-thread solver pool, request context (ScopedValue) per
 *       request, and with {@code postgres} a circuit breaker in front of the roster store
 *       ({@link ResilienceConfiguration}).</li>
 *   <li>{@code llmobs} (P26): every AI interaction as GenAI spans to a self-hosted Langfuse; LangSmith only by
 *       explicit opt-in ({@link LlmObservabilityConfiguration}, component-scanned like ObservabilityConfiguration; ADR 0014). Use as {@code ai,llmobs}.</li>
 * </ul>
 *
 * <p>Properties (application.properties):
 * <ul>
 *   <li>{@code rota.fixtures-dir}: fixtures folder; blank = walk up from the working directory.</li>
 *   <li>{@code rota.solver.spent-limit}, {@code rota.solver.unimproved-spent-limit}: ISO-8601
 *       durations, defaults match {@code new RosterSolver()} (PT30S / PT3S).</li>
 *   <li>{@code rota.datasource.*}: profile {@code postgres} only (application-postgres.properties).</li>
 *   <li>{@code rota.kafka.*}, {@code rota.events.*}, {@code rota.outbox.*}: profile {@code events}
 *       only (application-events.properties).</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Import({PersistenceConfiguration.class, MessagingConfiguration.class, ProjectionConfiguration.class,
        SearchConfiguration.class, JobsConfiguration.class,
        SagaConfiguration.class, GrpcConfiguration.class, BffConfiguration.class, AwsConfiguration.class,
        KnowledgeConfiguration.class, AiConfiguration.class})
public class RotaConfiguration {

    @Bean
    FixtureFiles fixtureFiles(@Value("${rota.fixtures-dir:}") String fixturesDir) {
        return new FixtureFiles(FixtureFiles.locate(fixturesDir));
    }

    @Bean
    RosterSolver rosterSolver(@Value("${rota.solver.spent-limit:PT30S}") String spentLimit,
                              @Value("${rota.solver.unimproved-spent-limit:PT3S}") String unimprovedSpentLimit) {
        return new RosterSolver(Duration.parse(spentLimit), Duration.parse(unimprovedSpentLimit));
    }

    @Bean
    SolverSchedulingAdapter schedulingAdapter(RosterSolver rosterSolver, ObjectProvider<SolverPool> solverPool) {
        // P27: profile resilience supplies a bounded platform-thread pool; otherwise the caller's thread (unchanged).
        return new SolverSchedulingAdapter(rosterSolver, new RosterRepairer(rosterSolver), solverPool.getIfAvailable(SolverPool::direct));
    }

    /** Default storage; replaced by the PostgreSQL adapter under profile {@code postgres}. */
    @Bean
    @Profile("!postgres")
    InMemoryRosterRepository rosterRepository() {
        return new InMemoryRosterRepository();
    }

    /** No database, no transaction; replaced by TransactionalUnitOfWork under profile {@code postgres}. */
    @Bean
    @Profile("!postgres")
    UnitOfWork directUnitOfWork() {
        return UnitOfWork.direct();
    }

    /** Events dropped; replaced by the outbox writer under profile {@code events}. */
    @Bean
    @Profile("!events")
    DomainEventPort discardEvents() {
        return DomainEventPort.discard();
    }

    /**
     * Fail fast: "events" alone would silently lose events (no outbox without PostgreSQL). Startup
     * fails either here or earlier on the missing DataSource; both name the problem.
     */
    @Bean
    @Profile("events & !postgres")
    Object eventsRequirePostgres() {
        throw new IllegalStateException(
                "Spring profile 'events' requires profile 'postgres' (the outbox table lives in PostgreSQL). "
                        + "Use spring.profiles.active=postgres,events");
    }

    /** Fail fast, as for "events": the read model and processed_event live in PostgreSQL. */
    @Bean
    @Profile("projection & !postgres")
    Object projectionRequiresPostgres() {
        throw new IllegalStateException(
                "Spring profile 'projection' requires profile 'postgres' (read_roster lives in PostgreSQL). "
                        + "Use spring.profiles.active=postgres,projection");
    }

    /** Fail fast: search documents are built from the roster tables and the read model in PostgreSQL. */
    @Bean
    @Profile("search & !postgres")
    Object searchRequiresPostgres() {
        throw new IllegalStateException(
                "Spring profile 'search' requires profile 'postgres' (documents are built from PostgreSQL). "
                        + "Use spring.profiles.active=postgres,search");
    }

    /** Fail fast: saga steps are persisted in PostgreSQL (V7) and the event goes out through Kafka. */
    @Bean
    @Profile("saga & !postgres")
    Object sagaRequiresPostgres() {
        throw new IllegalStateException(
                "Spring profile 'saga' requires profile 'postgres' (saga_instance / saga_step live in PostgreSQL). "
                        + "Use spring.profiles.active=postgres,events,saga");
    }

    @Bean
    @Profile("saga & !events")
    Object sagaRequiresEvents() {
        throw new IllegalStateException(
                "Spring profile 'saga' requires profile 'events' (RosterRepaired is sent with the Kafka EventSender). "
                        + "Use spring.profiles.active=postgres,events,saga");
    }

    @Bean
    Clock rotaClock() {
        return Clock.systemUTC();
    }

    @Bean
    SolveRoster solveRoster(FixturePort fixtures, SchedulingPort scheduling, RosterRepository rosters,
                            UnitOfWork unitOfWork, DomainEventPort events, Clock rotaClock) {
        return new SolveRoster(fixtures, scheduling, rosters, unitOfWork, events, rotaClock);
    }

    @Bean
    RepairSickCall repairSickCall(FixturePort fixtures, SchedulingPort scheduling, RosterRepository rosters,
                                  UnitOfWork unitOfWork, DomainEventPort events, Clock rotaClock) {
        return new RepairSickCall(fixtures, scheduling, rosters, unitOfWork, events, rotaClock);
    }

    @Bean
    GetRoster getRoster(RosterRepository rosters) {
        return new GetRoster(rosters);
    }

    /**
     * P23: the dossier is the roster's REST JSON ({@link RosterResponse}), written with the same JSON mapper
     * as the API responses. UNVERIFIED (QUESTIONS.md P23 A5): Boot 4 auto-configures a Jackson 3 JsonMapper.
     */
    @Bean
    @Profile("aws")
    ExportRoster exportRoster(RosterRepository rosters, ArtifactStore artifactStore, JsonMapper jsonMapper) {
        return new ExportRoster(rosters, artifactStore, roster -> jsonMapper.writeValueAsBytes(RosterResponse.from(roster)));
    }

    @Bean
    @Profile("aws")
    DownloadArtifact downloadArtifact(ArtifactStore artifactStore,
                                      @Value("${rota.aws.download-validity:PT15M}") String validity) {
        return new DownloadArtifact(artifactStore, Duration.parse(validity));
    }
}
