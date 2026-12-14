# Architecture

Five views of the same system. The README has the one-picture overview; this page has the detail. Every
box names a module or a file you can open. Decisions behind each view are in `docs/adr/`.

## 1. Context map

Rota is one deployable with enforced module boundaries (ADR 0017). The map shows who depends on whom and
which translation sits between them. Arrows point from downstream to the upstream it depends on.

```mermaid
flowchart TB
    subgraph core[Core: no framework below this line]
        domain[Scheduling domain<br>domain/]
        solver[Solving<br>solver/ - Timefold]
        app[Use cases<br>application/]
    end

    legacy[Legacy HR export<br>fixtures/legacy/hr-roster.json] -. translated by .-> acl[Anti-corruption layer<br>acl/]
    acl --> app

    rest[REST<br>bootstrap/] --> app
    grpc[gRPC, internal<br>grpc/] --> app
    bff[GraphQL BFF<br>bff/] --> app
    gateway[Edge gateway<br>gateway/, own process] -->|HTTP| rest

    app --> domain
    solver --> domain
    app -->|SchedulingPort| solver

    persistence[Publishing<br>persistence/ - roster + outbox] --> app
    messaging[Event relay<br>messaging/] --> persistence
    projection[Read side<br>projection/] -->|events: published language| messaging
    search[Search<br>search/] -->|events: published language| messaging
    jobs[Jobs<br>jobs/] --> app
    saga[Publish-repair saga<br>saga/] --> app
    knowledge[Policies + retrieval<br>knowledge/] --> app
    ai[Explanations<br>ai/] --> app
    ai --> knowledge
    aws[Artifacts<br>aws/ - S3 API] --> app
```

- The domain and application layers see no adapter, no Spring AI, no Timefold, no Kafka and no AWS. Each
  rule is an ArchUnit test (`domain/src/test/java/dev/rota/domain/ArchitectureTest.java` and one
  `*ArchitectureTest.java` per module).
- The legacy HR model never crosses the ACL (`acl/src/test/java/dev/rota/acl/AclArchitectureTest.java`).
- Events are the published language between publishing and the read side: ids, types and payloads are the
  same whichever relay sends them (ADR 0003).

## 2. Outbox, CDC and projections

A roster and its event are written in one transaction. Then either relay publishes the event; consumers
deduplicate on the event id, so at-least-once delivery has one effect (HARD-PROBLEMS 4-6).

```mermaid
flowchart LR
    uc[SolveRoster / RepairSickCall] -->|UnitOfWork| tx

    subgraph tx[One PostgreSQL transaction]
        roster[(roster, assignment,<br>unassigned_seat, roster_change)]
        outbox[(outbox)]
    end

    outbox -->|rota.outbox.relay=polling<br>select ... for update skip locked| poller[OutboxPollingLoop]
    outbox -->|rota.outbox.relay=cdc<br>WAL, slot rota_outbox| debezium[Debezium connector<br>EventRouter SMT]
    poller --> topic[(Kafka topic<br>rota.Roster.events)]
    debezium --> topic

    topic -->|group rota-projection| proj[ProjectionListener]
    proj -->|processed_event dedup| read[(read_roster)]
    read --> cache[(Redis cache-aside)]
    cache --> readapi[GET /api/read/rosters/id]

    topic -->|group rota-search| idx[SearchListener]
    idx --> es[(Elasticsearch<br>rota-rosters)]
```

- Polling came first (ADR 0002) because it needs nothing but the database. CDC came once Kafka Connect
  existed (ADR 0003). Polling is still the default; in `cdc` mode the poller is built disabled, so a row is
  never sent by both relays.
- Proof: `persistence/src/test/java/dev/rota/persistence/OutboxTransactionTest.java`,
  `bootstrap/src/test/java/dev/rota/bootstrap/CdcOutboxApiTest.java`,
  `bootstrap/src/test/java/dev/rota/bootstrap/ChaosDuplicateDeliveryTest.java`.

## 3. Publish-repair saga with compensation

Publishing a repair touches MongoDB, PostgreSQL and Kafka. There is no transaction across them, so each
step is persisted and a failure compensates the completed steps, newest first. Compensation marks state
and releases pins; it never deletes data.

```mermaid
sequenceDiagram
    participant API as SagaController
    participant S as PublishRepairSaga
    participant DB as saga_instance / saga_step
    API->>S: POST /api/sagas/publish-repair
    S->>DB: 1 LOAD_DOSSIER done
    S->>DB: 2 VALIDATE_REPAIR done
    S->>DB: 3 PERSIST_READ_MODEL done
    S--xS: 4 EMIT_ROSTER_REPAIRED fails (for example, Kafka down)
    S->>DB: compensate 3, then 2, then 1 (newest first)
    S->>DB: saga COMPENSATED
    S-->>API: final state with every step
```

- Calls to the solver, Kafka and MongoDB are guarded by Resilience4j (bulkhead, circuit breaker, retry)
  in `saga/src/main/java/dev/rota/saga/SagaResilience.java`.
- Proof: `bootstrap/src/test/java/dev/rota/bootstrap/SagaApiTest.java`,
  `saga/src/test/java/dev/rota/saga/SagaResilienceTest.java`.

## 4. GitOps flow

The deployment source of truth is this repository. A merge to `main` is the only way a change reaches the
cluster (ADR 0007).

```mermaid
flowchart LR
    dev[Pull request] -->|required checks: ci.yml| main[main branch]
    tag[v* tag] --> release[release.yml]
    release -->|build, push| ghcr[(ghcr.io image)]
    release -->|cosign keyless sign<br>SBOM attestation| ghcr
    release -->|notes from CHANGELOG.md<br>both SBOMs| ghrel[GitHub Release]

    main -->|deploy/helm/rota| argo[Argo CD Application<br>auto sync, prune, self-heal]
    argo -->|AppProject rota:<br>one repo, one namespace,<br>no cluster-scoped kinds| ns[namespace rota in kind]
    ghcr -.->|image tag in values.yaml| ns
    ns --> mesh[Istio ambient<br>ztunnel mTLS, L4 AuthorizationPolicy]
```

- The namespace and the PostgreSQL secret are created by `scripts/k8s-up.ps1`, outside Git; secrets are
  never committed.
- The cluster does not yet refuse unsigned images; that admission policy is ROADMAP P32.
- Files: `deploy/argocd/application.yaml`, `deploy/argocd/appproject.yaml`, `deploy/helm/rota/`,
  `.github/workflows/release.yml`.

## 5. Observability fan-out

The API exports once. The collector fans each signal out to two backends, so the same trace or log line
can be read in either tool (ADR 0004). LLM traces go to a self-hosted Langfuse (ADR 0014).

```mermaid
flowchart LR
    api[Rota API<br>profile obs2] -->|OTLP traces| col[OpenTelemetry Collector]
    api -->|loki4j logs| col
    prom[Prometheus] -->|scrape /actuator/prometheus| api

    col -->|primary| tempo[(Tempo)]
    col -->|secondary| jaeger[(Jaeger)]
    col -->|primary| loki[(Loki)]
    col -->|secondary| logstash[Logstash] --> es[(Elasticsearch rota-logs)] --> kibana[Kibana]
    prom -->|remote write| mimir[(Mimir)]

    tempo --> grafana[Grafana<br>dashboard + SLOs]
    loki --> grafana
    prom --> grafana

    api -->|profile llmobs, OTLP| langfuse[(Langfuse, self-hosted)]
    api -.->|off by default, needs a key| langsmith[(LangSmith)]
```

- Primary is the Grafana stack, because the SLOs in `docs/obs/SLO.md` are written in PromQL against it.
- Files: `platform/obs2/collector-config.yaml`, `platform/obs/prometheus.yml`, `platform/obs2/mimir.yaml`,
  `platform/obs2/logstash.conf`, `platform/compose/llmobs.yml`.
