# Rota Roadmap

Shift scheduling engine, built in 20 phases (P00–P19). Each phase is small, ends with a
verify command, and is checkpointed in `.agent/STATE.md`.

**Rules of the road**

- No phase is done until its verify command has been run and its real output recorded in
  `.agent/STATE.md`.
- Never skip ahead. If a verify fails, fix the current phase before moving on.
- The stack is chosen in P02; every later phase uses that stack.
- Keep each phase minimal. Do not build beyond the deliverables listed.

## Phase index

| Phase | Name | Goal | Verify |
| --- | --- | --- | --- |
| P00 | Bootstrap | Repo hygiene, agent rules, roadmap, preflight, license | `pwsh -File scripts/preflight.ps1` exits 0 |
| P01 | Domain & requirements | Glossary, entities, constraint taxonomy, sample data | Fixtures parse; glossary reviewed |
| P02 | Stack & skeleton | Pick stack, project files, build + test commands | Clean build and empty test run pass |
| P03 | Core domain model | Entities, value objects, invariants | Unit tests pass |
| P04 | Soft constraints & fairness | S1 preferences, S2n/S2w night/weekend fairness, S3 stability, S4 contract hours | `pwsh -NoProfile -File scripts/verify.ps1 p04` exits 0 |
| P05 | Sick-call repair | Repair a published roster after a sick call with minimum changes | `pwsh -NoProfile -File scripts/verify.ps1 p05` exits 0 |
| P06 | REST API v1 | Runnable Spring Boot API around the solver: solve, repair, get roster | `pwsh -NoProfile -File scripts/verify.ps1 p06` exits 0 |
| P07 | Calendar demo UI | Next.js week grid over the P06 API: solve, sick repair diff, score, unassigned | `pwsh -NoProfile -File scripts/verify.ps1 p07` exits 0 |
| P08 | Browser E2E demo smoke | Playwright drives the demo UI against the real API; screenshot | `pwsh -NoProfile -File scripts/verify.ps1 p08` exits 0 |
| P09 | PostgreSQL persistence | Rosters in PostgreSQL (JPA, Flyway) under profile `postgres`; local compose; Testcontainers tests | `pwsh -NoProfile -File scripts/verify.ps1 p09` exits 0 |
| P10 | Transactional outbox + Kafka | RosterSolved / RosterRepaired via a PostgreSQL outbox, polled to Kafka, under profile `events` | `pwsh -NoProfile -File scripts/verify.ps1 p10` exits 0 |
| P11 | Debezium CDC outbox routing | Debezium reads the outbox from the WAL and routes events to Kafka; `rota.outbox.relay=polling\|cdc` | `pwsh -NoProfile -File scripts/verify.ps1 p11` exits 0 |
| P12 | CQRS read model + Redis cache + idempotent consumer | read_roster from routed events, processed_event dedup, Redis cache-aside, `GET /api/read/rosters/{id}` | `pwsh -NoProfile -File scripts/verify.ps1 p12` exits 0 |
| P13 | Elasticsearch search projection | Own consumer group indexes rota-rosters; `GET /api/search/rosters`, `POST /api/search/reindex` | `pwsh -NoProfile -File scripts/verify.ps1 p13` exits 0 |
| P14 | Async jobs: RabbitMQ + MongoDB dossier | `POST /api/jobs/solve\|repair` -> 202, consumer runs the solver, dossier in MongoDB; idempotent; 3 attempts then DLQ; profile `jobs` | `pwsh -NoProfile -File scripts/verify.ps1 p14` exits 0 |
| P15 | Publish-repair saga + compensation + Resilience4j | 5 persisted steps (V7), compensation of completed steps, bulkhead / circuit breaker / retry; profile `saga` | `pwsh -NoProfile -File scripts/verify.ps1 p15` exits 0 |
| P16 | Observability as code | Profile `obs`: Prometheus metrics, OTLP traces to Tempo, JSON + Loki logs with traceId; obs compose stack, Grafana dashboard, SLOs | `pwsh -NoProfile -File scripts/verify.ps1 p16` exits 0 |
| P17 | Mimir + Jaeger + ELK behind one OTel Collector | Profile `obs2`: one OTLP pipeline, two backends per signal (ADR 0004); obs2 compose stack | `pwsh -NoProfile -File scripts/verify.ps1 p17` exits 0 |
| P18 | Security & quality gates | API image, hardening, ASVS + threat model, gitleaks / Trivy / SBOM (blocking), Sonar + ZAP reports (non-blocking until CI, ADR 0005) | `pwsh -NoProfile -File scripts/verify.ps1 p18` exits 0 |
| P19 | Observability & release | Logging, metrics, versioning, changelog | Release checklist passes |

---

## P00 — Bootstrap

**Goal:** Repo hygiene and agent workflow; nothing that compiles yet.

**Deliverables**

- `AGENTS.md` — agent rules (no invented versions, in-repo only, ONAY for destructive
  commands, phase-by-phase with verify output, minimal code, PowerShell one-liners,
  checkpoint to `.agent/STATE.md`).
- `docs/plan/ROADMAP.md` — this file.
- `scripts/preflight.ps1` — versions, free RAM, disk budget.
- `.gitignore`, `.gitattributes` (LF), `LICENSE` (Apache-2.0).
- `.agent/STATE.md` — checkpoint.

**Verify**

```powershell
pwsh -File scripts/preflight.ps1
```

Expected: exit code 0, all required checks OK.

---

## P01 — Domain & requirements

**Goal:** Agree on what is being scheduled before writing code.

**Deliverables**

- `docs/domain/GLOSSARY.md` — shift, employee, skill, availability, roster, constraint,
  penalty, publication.
- `docs/domain/REQUIREMENTS.md` — functional + non-functional requirements, hard vs soft
  constraint taxonomy.
- `fixtures/mini/` — small hand-made JSON/CSV input (2 employees, 1 week of shifts).

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify_p01.ps1
```

Expected: fixtures parse with a tiny loader; glossary terms all used in requirements.

---

## P02 — Stack & skeleton

**Goal:** Choose and pin the runtime/stack; create the project skeleton.

**Deliverables**

- Stack decision recorded in `docs/plan/STACK.md` with exact versions from preflight.
- Project file(s), solution layout, `scripts/build.ps1`, `scripts/test.ps1`.
- `scripts/verify.ps1` dispatcher used by later phases.

**Verify**

```powershell
pwsh -File scripts/build.ps1
pwsh -File scripts/test.ps1
```

Expected: clean build; test runner executes zero tests without error.

---

## P03 — Core domain model

**Goal:** Entities and value objects with invariants.

**Deliverables**

- Employee, Shift, Skill, Availability, Schedule, Roster types.
- Invariants enforced at construction (e.g. shift end after start, non-negative counts).

**Verify**

```powershell
pwsh -File scripts/test.ps1
```

Expected: domain unit tests pass, including invariant rejection cases.

---

## P04 — Soft constraints & fairness

**Goal:** Quality rules on top of the P03 hard rules and coverage, in the Timefold `solver` module.

**Scope changed 2026-11-25 (Samet).** The original P04 was "Constraints engine: constraint
interface `Evaluate(schedule) -> violations`, initial hard rule set". P03 already delivered the hard
rules (H1-H5) and coverage (M6) as Timefold constraints with ConstraintVerifier tests, and
Timefold is the binding constraint engine (STACK.md), so a hand-written evaluator would duplicate
it. P04 therefore covers the soft rules. No incremental repair or pinning, no DB, Docker, Spring
or REST.

**Deliverables**

- S1 preferences: PREFER / AVOID dates from `preferences.json`.
- S2n night fairness and S2w weekend fairness (D3 definitions; convex formula from
  CONSTRAINT-MODEL §4, not `loadBalance`).
- S3 stability: penalize changes from `previous-roster.json`.
- S4 contract-hours deviation (`contract_hours_per_week`, D4).
- ConstraintVerifier test per soft rule; solver tests showing balanced beats skewed, preferred beats
  avoided when hard rules allow, contract deviation is penalized, and changing the previous roster
  costs a stability penalty.
- `scripts/verify_p04.ps1`: build + tests + ArchUnit.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p04
```

Expected: exit code 0; all P03 and P04 tests pass; ArchUnit rules hold.

---

## P05 — Incremental sick-call repair

**Goal:** When someone calls in sick, repair the published roster with as few changes as possible
(CONSTRAINT-MODEL §5, simplified).

**Scope changed 2026-11-25 (Samet).** The original P05 was "Ingestion: readers for the fixture
formats into the domain model; clear parse errors". Repair was moved ahead because it builds
directly on the P03/P04 solver and is core product value. Ingestion is not dropped: fixtures
are already read by the test-only `FixtureLoader`, and production ingestion (validation and
readable parse errors) moves to a later phase, to be scheduled by Samet before the CLI phase
(originally P11; unscheduled since P11 was re-scoped to Debezium CDC).

**Deliverables**

- Input: published roster + sick call (employee; whole local date or datetime range; report time).
- The sick employee loses availability for the sick period from the report onward; their seats in
  that period are freed.
- Batch repair through the existing solver harness, with the published roster as warm start. Seats
  that started before the report are pinned (`@PlanningPin`) and never move. Future seats move only
  if needed; S3 stability (published roster as reference) discourages changes. No live
  `ProblemChange`.
- Output: repaired roster, change list against the published roster, unassigned seats with reasons.
- `fixtures/sick` (from mini, repairable) with README; mini plus the same sick call is the
  impossible-repair case.
- Tests: sick seats reassigned, unaffected seats unchanged, pinned seats never move, repair has no
  more changes than a full re-solve, impossible repair reports reasons with 0 hard. Determinism
  test written but disabled (UNVERIFIED).
- `scripts/verify_p05.ps1`: build + tests + ArchUnit.

**Not in scope:** repair window and urgency-weighted stability (CONSTRAINT-MODEL §5.2/§5.4), manager
locks, DB, Docker, Spring, REST.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p05
```

Expected: exit code 0; all P03-P05 tests pass; ArchUnit rules hold.

---

## P06 — REST API v1

**Goal:** A runnable REST API around the solver, so the P03-P05 engine can be used over HTTP.

**Scope changed 2026-11-25 (Samet).** The original P06 was "Scheduler v1: greedy assignment with
hard-constraint checks; mini fixture fully assigned, 0 hard violations". The Timefold solver
(P03-P05) already produces complete, legal assignments and the mini fixture is already fully
assigned with hard 0 (P03 verify), so a hand-written greedy scheduler would duplicate the binding
engine (STACK.md) and add nothing. P06 instead exposes the existing engine through Spring Web
(the stack's REST choice). P14 keeps the fuller API (list/create schedules, request validation,
problem+json errors) on top of P13 persistence. (2026-12-02: P14 was re-scoped to async jobs; the
fuller schedule API is not scheduled in any phase now, see P14.)

**Deliverables**

- Contract first: `docs/contracts/openapi/rota.yaml`.
- Application use cases `SolveRoster`, `RepairSickCall`, `GetRoster` with pure-Java ports
  (`SchedulingPort`, `FixturePort`, `RosterRepository`); no Spring, no Timefold in `application`.
- Bootstrap Spring Boot app wiring the use cases to a solver adapter, an in-memory roster
  repository, and a fixture adapter over `fixtures/`.
- Endpoints: `GET /api/health`; `POST /api/rosters/solve?fixture=mini|tight`;
  `POST /api/rosters/repair?fixture=sick`; `GET /api/rosters/{id}`. JSON DTOs: roster, score
  summary, unassigned seats with reasons, change list. Unknown fixture 400, unknown id 404.
- `scripts/run-api.ps1`: dot-sources `env.ps1`, starts the bootstrap app.
- Tests: MockMvc integration tests for every endpoint, application unit tests with fakes,
  ArchUnit (domain and application: no Spring, no Timefold).
- `scripts/verify_p06.ps1`: build + tests + MockMvc report + ArchUnit.

**Not in scope:** database, Docker, Kafka, Next.js/UI, auth, uploading problems over HTTP.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p06
```

Expected: exit code 0; all P03-P06 tests pass; ArchUnit rules hold.

---

## P07 — Calendar demo UI

**Goal:** See the solver's work in a browser: a week roster, a sick-call repair diff, the score
and every empty seat with its reasons, all from the real P06 API.

**Scope changed 2026-11-27 (Samet).** The original P07 was "Scoring: a penalty function combining
soft-constraint weights, deterministic and pure". That already exists: the Timefold
`HardMediumSoftScore` with H1-H5, M6 and S1-S4 (P03/P04) is the score, and the API returns it
(P06). A second hand-written scoring function would duplicate the binding engine (STACK.md). P07
instead adds the frontend demo (Next.js is the stack's frontend). P15 keeps the full schedule board
(manual edits with revalidation, violation highlights).

**Deliverables**

- `web/`: Next.js App Router + React + TypeScript. Dependencies are exactly `next`, `react`,
  `react-dom`, `typescript`, `@types/react` and `@types/node`, at the versions in VERSIONS.md. No
  UI library and no state library; plain CSS.
- Week grid: days as rows, employees as columns, shift cells; empty seats in their own column.
- Buttons "Solve mini", "Solve tight" and "Sick repair" call
  `POST /api/rosters/solve?fixture=…` and `POST /api/rosters/repair?fixture=sick`.
- Sick repair diff: changed cells highlighted (new seat marked "was …", lost seat struck through
  "now …"), plus the change list.
- Panel: score summary (hard / medium / soft, feasible) and unassigned seats with reasons.
- API base URL from `NEXT_PUBLIC_API_BASE`, default `http://localhost:8080`. Loading and error
  states; no fake data.
- Diff and format logic as pure functions in `web/lib` (`grid.ts`, `format.ts`, `api.ts` helpers).
- Backend: CORS for `/api/**` from `rota.cors.allowed-origins` (default `http://localhost:3000`) so
  the browser may call the API; MockMvc `CorsTest`.
- `scripts/verify_p07.ps1`: layout, exact version pins against VERSIONS.md, `npm install`,
  typecheck (`next typegen && tsc --noEmit`), `next build`.

**Not in scope:** manual edits, auth, persistence, a JS test runner (no extra dependencies allowed;
the `web/lib` functions are pure so a runner can be added later), Docker.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p07
```

Expected: exit code 0. The first run downloads npm packages. The P06 verify also stays green with
the CORS test.

---

## P08 — Browser E2E demo smoke

**Goal:** Prove the whole demo works end to end in a real browser (UI → API → solver) and keep a
screenshot of the sick-call repair.

**Scope changed 2026-11-27 (Samet).** The original P08 was "Search: local search / simulated
annealing with a seedable RNG; beats the greedy baseline on mini". Timefold (P03-P05) already is
the search engine: construction heuristic plus local search, configured in `RosterSolver`. There
is no greedy baseline any more: P06 replaced the greedy scheduler. A hand-written search would
duplicate the binding engine (STACK.md). P08 instead locks in the demo with browser tests.

**Deliverables**

- API CORS for the web origin `http://localhost:3000`, configurable via `rota.web.origin`
  (renames P07's `rota.cors.allowed-origins`). `CorsTest` covers the default origin and
  `WebOriginPropertyTest` covers the property.
- `e2e/`: Playwright with `@playwright/test` at the VERSIONS.md version only, Chromium only.
  `playwright.config.ts` starts the API (`scripts/run-api.ps1 -SkipBuild`) and the web app
  (`next build` + `next start`) automatically.
- Tests:
  1. Solve mini: the grid renders, 14 assigned cells, score feasible.
  2. Solve tight: the unassigned panel shows 3 seats with reasons.
  3. Sick repair: changed cells highlighted (2 cells: E2 lost and E3 gained S06#0) and the
     change list visible.
- Screenshot `docs/demo/rota-demo.png` after the sick repair.
- `scripts/verify_p08.ps1`: build API, `npm install` (web, e2e),
  `npx playwright install chromium`, run E2E, check the screenshot was written.

**Not in scope:** DB, Docker, Kafka, other browsers, visual diffing, CI pipeline.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p08
```

Expected: exit code 0. The first run downloads npm packages and Chromium. Ports 8080 and 3000
must be free.

---

## P09 — PostgreSQL persistence

**Goal:** Stored rosters survive restarts: PostgreSQL behind the existing application roster port,
without touching domain, application or the default in-memory demo.

**Scope changed 2026-11-27 (Samet).** The original P09 was "Optimization (optional): a CP-SAT /
ILP exact solve as a test oracle". The binding solver is Timefold (STACK.md); CP-SAT/ILP is not
in the stack and would need an ADR. The original P13 "Persistence: repository + SQLite" conflicts
with STACK.md (PostgreSQL, Flyway, Spring Data JPA). Persistence moves here, on the stack's
database. P13 is now covered by P09 and needs re-scoping by Samet.

**Deliverables**

- `platform/compose/postgres.yml`:
  - postgres only, image tag from VERSIONS.md, ports `127.0.0.1:5432:5432`, env from `.env`;
  - named volume `rota-pgdata`, healthcheck, no `version:` key.
- `.env.example` with `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`. `.env` stays gitignored.
- New Maven module `persistence`: JPA entities, a Spring Data repository, and an adapter
  implementing the application `RosterRepository` port. Domain and application stay pure.
- Flyway migrations V1-V4: `roster`, `assignment`, `unassigned_seat`, `roster_change`.
- Bootstrap wires the PostgreSQL adapter only under Spring profile `postgres`. The default profile
  stays in-memory, so the P08 E2E is unaffected.
- Scripts:
  - `scripts/dev-up.ps1`: start the compose stack and wait for health;
  - `scripts/dev-down.ps1`: stop it without `-v`, never deleting volumes;
  - `scripts/run-api-postgres.ps1`: API with profile `postgres`.
- Testcontainers integration tests (real PostgreSQL) for the adapter and for the API under
  profile `postgres`; a default-profile wiring test.
- ArchUnit: domain and application must not depend on Spring, Timefold or JPA.
- `scripts/verify_p09.ps1`: compose checks + `docker compose config` + build + tests + ArchUnit.

**Not in scope:** Docker for the API or web app, Kafka, Redis, employees/shifts tables, data
retention, backups.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p09
```

Expected: exit code 0 with Docker running. The first run pulls the postgres image.

---

## P10 — Transactional outbox + Kafka

**Goal:** Announce roster changes on Kafka without a dual write: events are stored in the same
PostgreSQL transaction as the roster and published by a relay (ADR 0002).

**Scope changed 2026-11-30 (Samet's P10 brief).** The original P10 was "Validation: independent
checker for any schedule, human-readable violation report". Samet's P10 brief replaces it with the
transactional outbox + Kafka work below. Validation is not dropped. It moves unscheduled to a
later phase, and Samet places it before the CLI phase (originally P11, now unscheduled), whose
`validate` command depends on it.

**Deliverables**

- `platform/compose/kafka.yml`:
  - apache/kafka tag from VERSIONS.md, single-node KRaft, no ZooKeeper;
  - `127.0.0.1:9092`, named volume `rota-kafkadata`, healthcheck, no `version:` key.
- Flyway V5: `outbox` table (id, aggregate_type, aggregate_id, event_type, payload jsonb,
  occurred_at, published_at null, attempts) + a partial index for unpublished polling.
- Domain events as pure records: `RosterSolved`, `RosterRepaired`. Domain stays framework-free.
- Application ports `DomainEventPort` + `UnitOfWork`. The persistence adapter writes the outbox
  row in the same transaction as the roster write (no dual write).
- New module `messaging`:
  - Kafka producer adapter;
  - outbox poller: `select ... where published_at is null order by occurred_at limit n for update skip locked`;
  - publish, then mark published; on failure, increment attempts.
- Everything event-related only under Spring profile `events` (with `postgres`). The default
  profile is unchanged, so the P08 E2E stays green.
- `scripts/dev-up.ps1` / `dev-down.ps1` gain `-Stack postgres|kafka|all`; never `down -v`.
  `scripts/run-api-postgres.ps1 -Events`.
- Testcontainers tests (real PostgreSQL + Kafka):
  1. solve -> outbox row exists, in the same transaction;
  2. poller publishes -> consumer receives the event;
  3. Kafka down -> roster saved, outbox row stays unpublished, no data loss;
  4. concurrent pollers never publish the same row twice (SKIP LOCKED).
- ArchUnit: domain and application must not depend on Spring, Timefold, JPA or Kafka.
- ADR 0002: polling outbox now, Debezium CDC later, same outbox table.
- `scripts/verify_p10.ps1`: compose config + build + tests + ArchUnit.

**Not in scope:** Debezium / Kafka Connect, consumers inside Rota, schema registry, outbox
retention, Docker for the API.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p10
```

Expected: exit code 0 with Docker running. The first run pulls the postgres and apache/kafka images.

---

## P11 — Debezium CDC outbox routing

**Goal:** Publish the P10 outbox from PostgreSQL's WAL with Debezium instead of the in-process
poller, keeping the poller as a switchable fallback (ADR 0003).

**Scope changed 2026-11-30 (Samet's P11 brief).** The original P11 was "CLI: `validate`, `solve`,
`export` commands with exit codes 0/1/2". Samet's P11 brief replaces it with Debezium CDC, the
next step planned in ADR 0002. The CLI is not dropped. It moves unscheduled to a later phase that
Samet places, after the Validation phase it depends on (see P10).

**Deliverables**

- `platform/compose/connect.yml`:
  - debezium/connect tag from VERSIONS.md, `127.0.0.1:8083`;
  - depends on kafka + postgres health, no `version:` key.

  postgres.yml, kafka.yml and connect.yml form one compose project `rota`.
- `postgres.yml`: `wal_level=logical`, `max_wal_senders`, `max_replication_slots`; volume and port
  unchanged. `kafka.yml`: internal listener `kafka:29092` for Connect.
- `platform/connect/outbox-connector.json`:
  - Debezium PostgreSQL source: pgoutput, slot `rota_outbox`, `table.include.list=public.outbox`,
    publication autocreate `filtered`;
  - outbox EventRouter: routes by `aggregate_type`, key `aggregate_id`, payload from the jsonb
    column, event id as header `eventId`.
- `scripts/register-outbox-connector.ps1`: PUT the config to Connect REST; non-zero on error.
- `rota.outbox.relay = polling | cdc`. `polling` keeps P10; `cdc` disables the poller, so nothing
  is published twice. The default profile still emits nothing.
- `dev-up.ps1` / `dev-down.ps1 -Stack connect`; never `down -v`.
- Testcontainers tests (PostgreSQL with logical WAL + Kafka + Connect):
  1. the connector registers;
  2. solve roster -> the event lands on the routed topic with the poller disabled;
  3. exactly one event per outbox row, no duplicates;
  4. a rolled-back transaction produces no event.
- ArchUnit rules unchanged and still passing.
- ADR 0003: CDC replaces polling, why, and how to fall back.
- `scripts/verify_p11.ps1`.

**Not in scope:** Schema Registry / Avro, outbox retention, production Connect deployment,
consumers inside Rota.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p11
```

Expected: exit code 0 with Docker running. The first run pulls the debezium/connect image.

---

## P12 — CQRS read model + Redis cache + idempotent consumer

**Goal:** A query side built from the roster events, which deduplicates redelivered events and is
cached in Redis, without touching the write side.

**Scope changed 2026-12-01 (Samet's P12 brief).** The original P12 was "Export: CSV / iCal / PDF
roster output". Samet's P12 brief replaces it with the CQRS read side below. Export is not
dropped. It moves unscheduled to a later phase that Samet places.

**Deliverables**

- Flyway V6: `read_roster` (one row per roster, from its latest event) + `processed_event`
  (`event_id` primary key = unique).
- New module `projection`:
  - Kafka consumer on the routed topics (`rota[.].+[.]events`);
  - per event, one transaction: insert into `processed_event` (on conflict do nothing) and upsert
    `read_roster`. A duplicate event is a no-op.
- Redis cache adapter: cache-aside for the read-model JSON, TTL, evicted on RosterRepaired.
- `GET /api/read/rosters/{id}` returns the read model; contract in `rota.yaml` (`getReadRoster`,
  `ReadRoster`).
- Everything only under Spring profile `projection` (with `postgres`). The default profile is
  unchanged, so the P08 E2E stays green.
- `platform/compose/redis.yml`: redis tag from VERSIONS.md, `127.0.0.1:6379`, named volume,
  healthcheck, no `version:` key. `dev-up.ps1` / `dev-down.ps1 -Stack redis`; never `down -v`.
- Testcontainers tests (PostgreSQL + Kafka + Redis):
  1. event -> read model updated;
  2. duplicate event -> no double processing;
  3. cache hit after the first read;
  4. a repair event evicts the cache.
- ArchUnit: domain and application must not depend on Spring, Timefold, JPA, Kafka or Redis.
- `scripts/verify_p12.ps1`: compose config + build + tests + ArchUnit.

**Not in scope:** read-model rebuild/replay tooling, cache stampede protection, Redis auth/TLS,
read endpoints for lists or search.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p12
```

Expected: exit code 0 with Docker running. The first run pulls the redis image.

---

## P13 — Elasticsearch search projection

**Goal:** Full-text and employee/date search over rosters, fed by the same events as the P12 read
model but with its own consumer, and rebuildable from the read model.

**Scope changed 2026-12-01 (Samet's P13 brief).** The original P13 was "Persistence: repository +
SQLite storage". It was already superseded by P09 (PostgreSQL) and marked for re-scoping on
2026-11-27. Samet's P13 brief replaces it with the search projection below. Employee/shift storage,
if still wanted, needs a new phase.

**Deliverables**

- `platform/compose/elasticsearch.yml`:
  - image tag from VERSIONS.md, single node, `127.0.0.1:9200`, `ES_JAVA_OPTS -Xms512m -Xmx1g`;
  - named volume, healthcheck, no `version:` key;
  - dev only: `xpack.security.enabled=false`, loopback, with a warning comment.
- New module `search`:
  - Kafka consumer with its own group (`rota-search`, separate from `rota-projection`);
  - indexes roster documents into `rota-rosters`;
  - document id = roster id, so redelivery overwrites and never duplicates.
- Endpoints, documented in `rota.yaml`:
  - `GET /api/search/rosters?q=&employeeId=&from=&to=`;
  - `POST /api/search/reindex` (rebuilds the index from the read model).
- Everything only under Spring profile `search` (with `postgres`). The default profile is
  unchanged, so the P08 E2E stays green.
- `dev-up.ps1` / `dev-down.ps1 -Stack elasticsearch`; never `down -v`.
- Testcontainers tests (PostgreSQL + Kafka + Elasticsearch):
  1. event -> document indexed;
  2. duplicate event -> still exactly one document;
  3. search by employee and date range returns the expected roster;
  4. reindex rebuilds the index from the read model after the documents are deleted.
- ArchUnit: domain and application must not depend on Spring, Timefold, JPA, Kafka, Redis or
  Elasticsearch.
- `scripts/verify_p13.ps1`.

**Not in scope:** Elasticsearch security/TLS (dev only), paging beyond 50 hits, aliases or
zero-downtime reindex, analyzers for fuzzy text.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p13
```

Expected: exit code 0 with Docker running, once VERSIONS.md has the `elasticsearch` image row.

---

## P14 — Async jobs: RabbitMQ + MongoDB dossier

**Goal:** Run solve and repair as background jobs: the API answers at once with a job id, a queue
consumer runs the solver, and the result is kept as a job dossier.

**Scope changed 2026-12-02 (Samet's P14 brief).** The original P14 was "API: REST endpoints for
schedules (list/create schedules, request validation, problem+json errors)". P06 already exposes
solve / repair / get roster over REST, and STACK.md lists RabbitMQ (async task queue) and MongoDB
(document store) as binding but still unused; their versions were resolved for this phase. Samet's
brief replaces P14 with the async jobs below. List/create schedules and problem+json errors, if
still wanted, need a new phase.

**Deliverables**

- `platform/compose/mongodb.yml`: mongo tag from VERSIONS.md, `127.0.0.1:27017`, named volume,
  healthcheck, no `version:` key; local dev only.
- `platform/compose/rabbitmq.yml`: rabbitmq management tag from VERSIONS.md, `127.0.0.1:5672` and
  `15672`, named volume, healthcheck, no `version:` key; `RABBITMQ_DEFAULT_USER` /
  `RABBITMQ_DEFAULT_PASSWORD` from `.env` (both in `.env.example`).
- New module `jobs`:
  - `POST /api/jobs/solve?fixture=mini|tight` and `POST /api/jobs/repair?fixture=sick` -> 202 + jobId;
  - `GET /api/jobs/{id}` -> status + result dossier; `GET /api/jobs/dlq` -> dead-letter depth;
  - RabbitMQ producer enqueues; the consumer runs the solver and writes the dossier to MongoDB
    (jobId, fixture, operation, score, assignments, unassigned, changes, timestamps);
  - idempotent consumer: a duplicate delivery of a job id is a no-op;
  - retry with at most 3 attempts, then the message goes to the DLQ.
- `rota.yaml` documents the job endpoints.
- Everything only under Spring profile `jobs`. The default profile is unchanged, so the P08 E2E
  stays green.
- `dev-up.ps1` / `dev-down.ps1 -Stack mongodb|rabbitmq|jobs`; never `down -v`.
- Testcontainers tests (RabbitMQ + MongoDB):
  1. enqueue -> consumer processes -> dossier stored;
  2. duplicate delivery -> no double processing;
  3. failing job -> retries -> DLQ;
  4. GET job status returns the result.
- ArchUnit: domain and application must not depend on Spring, Timefold, JPA, Kafka, Redis,
  Elasticsearch, MongoDB or RabbitMQ.
- `scripts/verify_p14.ps1`.

**Not in scope:** retry back-off (retries are immediate), reclaiming a job left RUNNING by a crash,
publisher confirms, MongoDB authentication (local dev only), job listing or cancellation.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p14
```

Expected: exit code 0 with Docker running.

---

## P15 — Publish-repair saga + compensation + Resilience4j

**Goal:** Publish a sick-call repair as a saga: every step is persisted, a failure compensates the
steps already done, and the calls to the solver, Kafka and MongoDB are guarded by Resilience4j.

**Scope changed 2026-12-02 (Samet's P15 brief).** The original P15 was "UI: schedule board (shifts
by day, employee list, violation highlights, manual assignment change)". P07 already ships a week
grid demo over the API, and the Resilience4j versions were resolved for this phase. Samet's brief
replaces P15 with the saga below. The fuller schedule board and manual edits, if still wanted, need
a new phase.

**Deliverables**

- Migration V7: `saga_instance` and `saga_step`.
- New module `saga`, the publish-repair orchestrator. Steps:
  1. `LOAD_DOSSIER`
  2. `VALIDATE_REPAIR`
  3. `PERSIST_READ_MODEL`
  4. `EMIT_ROSTER_REPAIRED`
  5. `MARK_PUBLISHED`
- Each step is persisted. On failure, the completed steps are compensated, newest first.
  Compensation marks state and releases pins; it never deletes data, volumes or fixtures.
- Endpoints, documented in `rota.yaml`:
  - `POST /api/sagas/publish-repair?fixture=sick` -> 202 + sagaId;
  - `GET /api/sagas/{id}` -> status + step history.
- Resilience4j, programmatic core (no starter), configured only under profile `saga`:
  - a bulkhead around solver execution;
  - circuit breaker + retry around the Kafka emit and the MongoDB dossier write.
- Everything only under Spring profile `saga` (with `postgres,events`). The default profile is
  unchanged, so the P08 E2E stays green.
- Tests:
  1. happy path saga completes;
  2. forced failure at EMIT triggers compensation;
  3. circuit breaker opens after repeated failures;
  4. bulkhead rejects excess concurrent solver calls;
  5. retry succeeds on a transient failure.
- ArchUnit: domain and application must not depend on Spring, Timefold, JPA, Kafka, Redis,
  Elasticsearch, MongoDB, RabbitMQ or Resilience4j.
- `scripts/verify_p15.ps1`.

**Not in scope:**
- resuming a saga interrupted by a restart;
- a compensating event for an already-sent RosterRepaired;
- Resilience4j metrics or actuator endpoints.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p15
```

Expected: exit code 0 with Docker running.

---

## P16 — Observability as code

**Goal:** See what the API does: metrics, traces and logs, linked by trace id, with a dashboard and
SLOs, all defined in the repository.

**Scope changed 2026-12-02 (Samet's P16 brief).** The original P16 was "Auth & tenants: accounts,
roles, tenant isolation, authn/authz on API and UI". The observability images and the loki4j
version were resolved for this phase, and Samet's brief replaces P16 with observability. Auth and
tenants, if still wanted, need a new phase. The old P19 "Observability & release" still lists
logging and metrics; its observability part is covered here.

**Deliverables**

- App instrumentation, only under Spring profile `obs`:
  - metrics: micrometer-registry-prometheus, exposed at `/actuator/prometheus`;
  - traces: micrometer-tracing-bridge-otel + opentelemetry-exporter-otlp, to Tempo over OTLP;
  - logs: JSON console + loki4j logback appender to Loki, with the traceId in every line;
  - custom metrics: solve duration, repair duration, unassigned seat count, job DLQ depth, saga
    compensation count.
- `platform/compose/obs.yml`: prometheus, grafana, loki and tempo. Images from VERSIONS.md, every
  port on 127.0.0.1, named volumes, healthchecks, no `version:` key.
- `platform/obs/`:
  - `prometheus.yml` scrape config, `tempo.yaml`, `loki-config.yaml`;
  - Grafana datasource provisioning and one dashboard (HTTP rate, solve duration, unassigned
    seats, DLQ depth, saga compensations).
- `docs/obs/SLO.md`: two SLOs, each with a target, a measurement query and an error budget.
- `dev-up.ps1` / `dev-down.ps1 -Stack obs`; never `down -v`.
- `scripts/verify_p16.ps1`:
  1. compose config;
  2. build, tests and ArchUnit;
  3. live smoke: Prometheus `up{job="rota"} == 1`, a Tempo trace for service rota, and Loki lines
     with that traceId; the stack is stopped afterwards with its volumes kept.
- The default profile is unchanged, so the P08 E2E stays green. ArchUnit rules are unchanged.

**Not in scope:** alerting rules, Alertmanager, remote storage, production security for the obs
stack (local dev only).

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p16
```

Expected: exit code 0 with Docker running and port 8080 free.

---

## P17 — Mimir + Jaeger + ELK behind one OTel Collector

**Goal:** One collection pipeline with two backends per signal, so the same telemetry can be read
in the Grafana stack (P16) and in Mimir, Jaeger and Kibana.

**Scope changed 2026-12-03 (Samet's P17 brief).** The original P17 was "Notifications: email
templates + iCal publishing, dry-run mode". The Mimir, Jaeger, collector, Logstash and Kibana
images were resolved for this phase, and Samet's brief replaces P17 with this observability
extension. Notifications, if still wanted, need a new phase.

**Deliverables**

- **`platform/compose/obs2.yml`:**
  - services: mimir (monolithic), jaeger all-in-one, otel-collector-contrib, logstash, kibana (plus
    a one-shot data-view setup);
  - VERSIONS.md images, every port on 127.0.0.1, named volumes, no `version:` key;
  - collector host ports 4327->4317 and 4328->4318, because Tempo owns 4318;
  - Logstash heap 512m and Kibana memory capped;
  - cross-file addressing through host.docker.internal (host-gateway); existing compose files are
    not rewritten.
- **`platform/obs2/`:**
  - `collector-config.yaml`: OTLP gRPC+HTTP in; traces -> Tempo + Jaeger; logs -> Loki + Logstash;
    metrics exposed for Prometheus;
  - `logstash.conf`: from the collector to Elasticsearch index `rota-logs`;
  - `mimir.yaml`: monolithic, local storage;
  - a Kibana data view for `rota-logs`.
- **P16 files:** `prometheus.yml` gets `remote_write` to Mimir (everything else identical; P16 still
  passes without Mimir). Grafana gets Mimir and Jaeger datasources and a Prometheus-vs-Mimir panel.
- **App:** profile `obs2` = `obs` with OTLP (and the log push) going to the collector at
  `http://127.0.0.1:4328`. The `default` and `obs` profiles are unchanged.
- **ADR 0004:** single collection pipeline, dual backends; the Grafana stack is primary.
- **Scripts:**
  - `dev-up.ps1` / `dev-down.ps1 -Stack obs2`; never `down -v`.
  - `scripts/verify_p17.ps1`:
    1. compose config;
    2. build, tests and ArchUnit;
    3. live smoke (elasticsearch + obs + obs2 + API with obs2): Mimir `up{job="rota"} == 1`,
       Jaeger services contain rota, `rota-logs` count > 0, Kibana available; the stacks are
       stopped afterwards with their volumes kept.
- **ArchUnit:** rules unchanged.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p17
```

Expected: exit code 0 with Docker running, port 8080 free and enough memory for ELK.

---

## P18 — Security & quality gates

**Goal:** A container image for the API and local security and quality gates, with the blocking
ones enforced by verify now and the rest recorded until CI (P19) enforces them.

**Scope changed 2026-12-03 (Samet's P18 brief).** The original P18 was "Scale & performance"
(1k/10k/100k-shift benchmarks with recorded thresholds). The scanner, SonarQube, ZAP, Temurin JRE
and CycloneDX versions were resolved for this phase, and Samet's brief replaces P18 with security
and quality gates. Benchmarks, if still wanted, need a new phase.

**Deliverables**

- **Image:** `Dockerfile` (multi-stage on the VERSIONS.md Temurin JRE; Spring Boot layers extracted
  from the jar that `scripts/build.ps1` builds; non-root user; no secrets) and `.dockerignore`.
- **`platform/compose/quality.yml`:** sonarqube + dedicated sonar-db PostgreSQL, compose profile
  `quality` (on demand only), 127.0.0.1 ports, named volumes, healthchecks, no `version:` key.
  `dev-up.ps1` / `dev-down.ps1 -Stack quality`; never `down -v`.
- **`.env.example`:** `SONAR_TOKEN`, `SONAR_ADMIN_PASSWORD`, `SONAR_DB_USER`, `SONAR_DB_PASSWORD`.
- **SBOM:** cyclonedx-maven-plugin (aggregate, Java) and `@cyclonedx/cyclonedx-npm` (web).
- **App hardening (all profiles):** security response headers, no stack traces or exception
  details in error bodies, request size limits, validation of every query parameter and path
  segment on `/api/**` (`ApiHardeningFilter`, `ApiExceptionHandler`, `SecurityHardeningTest`).
- **Docs:** `docs/security/ASVS.md`, `docs/security/THREAT-MODEL.md`, ADR 0005.
- **Scripts:** `security-scan.ps1` (gitleaks, Trivy fs + image, SBOMs, all via `docker run`),
  `sonar-scan.ps1`, `zap-baseline.ps1`, `verify_p18.ps1`. Reports go to `docs/security/reports/`
  (gitignored except its README).
- **Gates (ADR 0005):** blocking now: build + tests + ArchUnit, Docker build, gitleaks clean, no
  CRITICAL Trivy finding (exceptions only in `.trivyignore` with a written justification), both
  SBOMs present. Recorded, non-blocking until P19 CI: Sonar quality gate, ZAP baseline.
- The default profile keeps its behaviour for valid requests, so the P08 E2E stays green.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p18
```

Expected: exit code 0 with Docker running and port 8080 free.

---

## P19 — CI/CD on GitHub Actions

**Goal:** Every pull request and every push to `main` runs the P18 gates on GitHub-hosted runners,
including Sonar and ZAP as blocking gates. A `v*` tag ships a signed image with an SBOM.

**Scope changed 2026-12-04 (Samet's P19 brief).** The original P19 was "Observability & release":
structured logging, metrics and a health check, a versioning policy, `CHANGELOG.md`, a release
checklist, and CI enforcing the P18 gates.
- The observability part is done: P16/P17 for logging and metrics, `/api/health` since P06.
- The action SHAs, the actionlint image and the Temurin 27 JDK were resolved for CI.
- Samet's brief replaces P19 with CI/CD. The release automation (`release.yml`) covers "shippable".
- `CHANGELOG.md`, a written versioning policy and a release checklist need a new phase, if they are
  still wanted.

**Deliverables**

- **Cross-platform scripts (Windows local + Linux CI):**
  - `scripts/env.ps1` finds JDK 27 in this order: an existing `JAVA_HOME`, then `.agent/MACHINE.md`,
    then the Windows Adoptium folders, then Linux `/usr/lib/jvm`. It defines `Invoke-Mvnw`, which
    runs `mvnw.cmd` on Windows and `./mvnw` on Linux.
  - `build.ps1`, `test.ps1`, `security-scan.ps1` (new `-Only`), `sonar-scan.ps1`, `zap-baseline.ps1`,
    `dev-up.ps1` and `dev-down.ps1` call Maven through `Invoke-Mvnw` where they use it, and use
    forward-slash paths.
  - No hardcoded machine paths.
- **`.github/workflows/ci.yml`** (pull_request + push to main):
  - jobs `build-test-archunit`, `web-typecheck-build`, `e2e-playwright`, `gitleaks`, `trivy`,
    `sbom`, `sonar-quality-gate`, `zap-baseline`;
  - actions pinned by the VERSIONS.md SHAs; `permissions: contents: read`;
  - concurrency with cancel-in-progress; Maven and npm caches;
  - reports uploaded as artifacts; GitHub-hosted runners only.
- **`.github/workflows/release.yml`** (tag `v*`):
  - builds the image and pushes it to ghcr.io with `GITHUB_TOKEN`;
  - signs it keyless with cosign (OIDC) and attaches the SBOM as a cosign attestation;
  - job permissions: `contents: read`, `packages: write`, `id-token: write`.
- **Gates (ADR 0005 amended):** the Sonar quality gate `rota-ci` (overall reliability and security
  rating A, on a throw-away SonarQube per run) and the ZAP FAIL rules
  (`docs/security/zap-rules.tsv`) block in CI. Locally they stay report-only.
- **Branch protection:** `docs/ci/BRANCH-PROTECTION.md` and `scripts/apply-branch-protection.ps1`
  (`gh api`). The script is idempotent: it adds the 8 checks and strict mode, and never weakens
  existing protection (`-DryRun`, `-SelfTest`).
- `SECURITY.md` (private vulnerability reporting) and `CONTRIBUTING.md` (local Windows run, how to
  reproduce CI).
- `scripts/verify_p19.ps1`:
  1. actionlint (docker) on both workflows;
  2. every `uses:` pinned to a 40-character SHA that matches VERSIONS.md;
  3. no self-hosted runner, and least-privilege permissions;
  4. Windows and Linux branches in the scripts;
  5. branch-protection self-test;
  6. build, tests and ArchUnit.
- The default profile behaviour is unchanged, so the P08 E2E stays green. It also runs in CI.

**Not in scope:** `CHANGELOG.md` and a versioning policy; deployment; a hosted Sonar service
(ADR 0005); Dependabot or Renovate; macOS/Windows CI runners.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p19
pwsh -NoProfile -File scripts/verify.ps1 p08
```

Expected: both exit 0 with Docker running. Then, after the push, the first `ci.yml` run on GitHub is
green, and `scripts/apply-branch-protection.ps1` requires its checks on `main`.

---

# Remaining arc: P20–P25 (Kubernetes and operations)

Added 2026-12-04 with Samet's P20 brief. P20 is specified in full. **P21–P25 are proposed scope
only** (company Claude sandbox): Samet confirms or changes each one before its brief, and versions are
resolved into VERSIONS.md first, as for every phase. P21 uses the Istio chart already recorded in
VERSIONS.md (P20 section, 1.30.9).

---

## P20 — Kubernetes + Helm + Argo CD GitOps + RBAC

**Goal:** Run the API, the web demo and a minimal PostgreSQL on a local kind cluster, deployed by Argo
CD from this repository (monorepo GitOps), with least-privilege RBAC.

**Deliverables**

- **`deploy/helm/rota`:** one chart.
  - API: the GHCR release image.
  - Web: templates present, `web.enabled=false` until a web image exists.
  - PostgreSQL: a Deployment, Service and PVC on the pinned official `postgres` image, not Bitnami.
  - Values for tag, replicas, resources, probes and env.
  - No secrets in values: the Secret `rota-postgres` is referenced by name.
  - Requests and limits sized for a 32 GB laptop.
  - `helm lint` passes.
- **`deploy/kind/kind-config.yaml`:** one control-plane node, cluster `rota`, `kindest/node` from
  VERSIONS.md, API server and `extraPortMappings` on 127.0.0.1 only.
- **`deploy/argocd/`:**
  - AppProject: one source repo, destination namespace `rota`, no cluster-scoped resources;
  - Application: path `deploy/helm/rota`, automated sync with prune and selfHeal;
  - Argo CD values: RBAC `policy.default: role:readonly`.
- **RBAC:** a ServiceAccount per workload (token not mounted) and a namespaced Role/RoleBinding with
  no rules. No ClusterRole, no `cluster-admin`.
- **Scripts:**
  - `k8s-up.ps1`: refuses while obs2/quality compose stacks run; then kind, Argo CD via Helm (pinned
    chart), the namespace and a generated Secret, AppProject/Application, and a wait for
    Synced + Healthy.
  - `k8s-down.ps1`: deletes only the kind cluster `rota`.
  - `verify_p20.ps1`, registered as `p20`.
- **ADR 0007:** monorepo GitOps; why only API + web + PostgreSQL run in the cluster; why
  Kafka/Elasticsearch/MongoDB stay in compose.

**Verify**

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p20
```

Steps:
1. helm lint and a Trivy config scan of `deploy/`;
2. `k8s-up`;
3. the Argo CD app is Synced + Healthy;
4. through a port-forward, `POST /api/rosters/solve?fixture=mini` returns a feasible score;
5. RBAC negative test (`kubectl auth can-i ... delete pods` → no);
6. selfHeal: a deleted Deployment comes back;
7. `k8s-down`.

Expected: exit 0 with Docker running, network access, and the P20 files pushed to the synced
revision.

---

## P21 — Istio ambient + mTLS + L4 authorization

**Status:** CODE_WRITTEN_UNVERIFIED (2026-12-08, company Claude sandbox). ADR 0008.

**Goal:** mTLS between workloads, and proof of it by identity-based authorization, without changing
the application or its pods.

- **Install:** `scripts/istio-up.ps1` installs Istio in **ambient** mode with Helm:
  - charts `base`, `istiod`, `cni`, `ztunnel`, all at 1.30.9 from VERSIONS.md, from
    `https://istio-release.storage.googleapis.com/charts` (repo-local Helm cache, no `helm repo add`);
    since 2026-12-14 from `https://blob.istio.io/istio-release/charts` (the old host was retired; ADR 0019);
  - `istiod` and `cni` with profile `ambient`;
  - it waits for istiod, `istio-cni-node` and `ztunnel`, then labels namespace `rota`
    `istio.io/dataplane-mode=ambient`.

  There is no sidecar injection and no `istio-injection` label. Istio is installed by the script,
  not by Argo CD: the `rota` AppProject stays free of cluster-scoped resources (ADR 0007).
- **Bring-up:** `scripts/k8s-up.ps1 -Istio` runs kind → Istio → Argo CD → app, and still refuses
  while heavy compose stacks run. It sets the Application's Helm parameter
  `istioTest.enabled=true`. Without `-Istio`, behaviour is the same as P20.
- **Chart (`istioTest.enabled`, default `false`):**
  - ServiceAccounts `rota-test-allowed` and `rota-test-denied`, with no Role and no token;
  - an `AuthorizationPolicy` `rota-api` (ALLOW, selector on the API pods), whose only rule is
    principal `cluster.local/ns/rota/sa/rota-test-allowed` on port 8080. Enforced at L4 by ztunnel,
    with no waypoint.
  - The AppProject admits `security.istio.io/AuthorizationPolicy`. The PostgreSQL NetworkPolicy also
    admits HBONE port 15008 from the API pods.
- **No mesh HTTP retry or timeout:** no waypoint, no `VirtualService`. The application owns retry
  (non-idempotent `POST /api/rosters/solve`, 30-second solver limit, P15 Resilience4j saga retry);
  ADR 0008.
- **Deferred to P22:** `PeerAuthentication` STRICT for the namespace, and ALLOW policies for the real
  callers (web → api, ingress → api).

**Verify:** `pwsh -NoProfile -File scripts/verify.ps1 p21`

1. **static:**
   - the Istio charts are pinned to one GA version, and the curl image is pinned;
   - the ambient label is set, and nothing enables sidecar injection;
   - no ALLOW-all, no ClusterRoleBinding or cluster-admin;
   - the policy has exactly one principal;
   - the AppProject whitelist admits the policy, and k8s-up runs in the right order;
   - `helm template` renders no Istio resources by default, and with `istioTest.enabled` it renders
     the two ServiceAccounts and one policy whose only principal is
     `cluster.local/ns/rota/sa/rota-test-allowed`.
2. **up:** `scripts/k8s-up.ps1 -Istio`.
3. **mesh:**
   - istiod, istio-cni-node and ztunnel are ready;
   - namespace `rota` is ambient and not sidecar-injected;
   - the pods have no `istio-proxy` container and are ambient-redirected.
4. **argocd:** the Application is Synced + Healthy, and AuthorizationPolicy `rota-api` is live with
   the single principal.
5. **allowed:** a curl pod running as `rota-test-allowed` calls
   `POST http://rota-api:8080/api/rosters/solve?fixture=mini` and gets 201, feasible, hard 0.
6. **denied:** a curl pod running as `rota-test-denied` sends the same request, and it must fail
   (reset, timeout or 403). This counts only if step 5 succeeded and the pod ran.
7. **down:** delete the curl pods, then `scripts/k8s-down.ps1` (cluster `rota` only).

## P22 — Internal gRPC + GraphQL BFF

**Status:** CODE_WRITTEN_UNVERIFIED (2026-12-08, company Claude sandbox). ADR 0009.

**Goal:** the same use cases over two more transports: typed gRPC for internal callers, a GraphQL
backend-for-frontend for external clients. REST stays for the current web; domain and application stay
pure.

- **Contracts first:** `docs/contracts/proto/rota.proto` (`rota.v1.SolverService`: `Solve`, `Repair`)
  and `docs/contracts/graphql/rota.graphqls` (`Query.roster(id)`, `Mutation.solve(fixture)`,
  `Mutation.repair(fixture)`). Both carry the same Roster data as the REST schema.
- **Module `grpc`:**
  - `SolverGrpcService` over `SolveRoster` / `RepairSickCall`, under profile `grpc` only, on
    127.0.0.1:9090 (grpc-netty-shaded, wired by hand);
  - stubs are generated from the contract into `grpc/target/generated-sources` and never committed;
  - versions from VERSIONS.md: grpc-bom 1.86.0, protobuf-java 4.36.2 (protoc), protobuf-maven-plugin
    5.1.13.
- **Module `bff`:**
  - Spring GraphQL resolvers over `SolveRoster` / `RepairSickCall` / `GetRoster`;
  - schema, `/graphql` and GraphiQL only under profile `bff`; the schema lives at
    `classpath:bff/graphql/`, so the default profile finds none.
- **Default profile unchanged:** no gRPC server and no `/graphql`; the web and the P08 E2E stay on REST.

**Verify:** `pwsh -NoProfile -File scripts/verify.ps1 p22`
- **static:** layout, contracts, no committed stubs, pins, profiles;
- **build + test**, then the stubs generated in `target`, and the gRPC/protobuf versions bootstrap
  resolves;
- **tests 1–2** (`GrpcProfileTest`): Solve mini is feasible; Repair sick returns its change.
- **tests 3–4** (`BffProfileTest`): mutation solve returns the score; query roster returns the
  stored roster.
- **test 5** (ArchUnit): domain/application do not depend on gRPC or GraphQL; the adapters are
  isolated.
- **wiring:** the default profile is unchanged.

The P08 browser E2E is checked separately with `verify p08`.

## P23 — LocalStack S3 artifact export + web GraphQL mode

**Status:** CODE_WRITTEN_UNVERIFIED (2026-12-08, company Claude sandbox). ADR 0010.

**Goal:**
- a downloadable roster dossier in S3, on LocalStack only (never real AWS);
- the web demo can run against the P22 GraphQL BFF as well as REST.

- **LocalStack:** `platform/compose/localstack.yml`:
  - `localstack/localstack:2026.11.2`, `SERVICES=s3`, 127.0.0.1:4566;
  - volume `rota-localstackdata`, with a healthcheck;
  - started with `scripts/dev-up.ps1 -Stack localstack`.
- **Port + use cases** (application): `ArtifactStore`, `ExportRoster`, `DownloadArtifact`. Domain and
  application stay free of the AWS SDK.
- **Module `aws`:** `S3ArtifactStore` (AWS SDK v2, BOM 2.60.1), under profile `aws` only:
  - endpoint override, path-style addressing, LocalStack's test credentials;
  - an AWS endpoint is refused at startup.
- **REST** (profile `aws`):
  - `POST /api/rosters/{id}/export` → 201 `{artifactId, key, rosterId, sizeBytes}`;
  - `GET /api/artifacts/{id}/download` → presigned URL;
  - missing roster → 404; LocalStack down → 503 `artifact_store_unavailable`, with the roster kept.
- **Web:** `NEXT_PUBLIC_API_MODE=rest|graphql` (default rest). In GraphQL mode, `web/lib/graphql.ts`
  (native fetch) calls the BFF `solve` / `repair` mutations and the `roster` query. REST mode is
  unchanged.
- **E2E:** the REST Playwright tests are unchanged. A new GraphQL config
  (`e2e/playwright.graphql.config.ts`) runs the API with profile bff on 8091 and the web in GraphQL
  mode on 3010.

**Verify:** `pwsh -NoProfile -File scripts/verify.ps1 p23`
- **static:** layout, pins, LocalStack only, compose (+ `docker compose config`), contract, web.
- **build + test.**
- **tests 1–3:** export writes the object and the presigned URL returns the same bytes; a missing
  roster gives 404; with LocalStack down the export fails cleanly (503).
- **test 4:** the GraphQL E2E (solve mini + sick repair).
- **test 5:** ArchUnit (no AWS SDK in domain or application).
- **wiring:** the default profile is unchanged. REST E2E: `verify p08`.

## P24 — MinIO default S3 + RAG foundation (pgvector, local ONNX embeddings)

**Goal:** remove the account dependency from the S3 path, and lay a RAG foundation that needs no
external AI service. ADR 0011, ADR 0012.

- **Part A:** `platform/compose/minio.yml` (`pgsty/silo` MinIO fork, 127.0.0.1:9000/9001); profile `aws`
  targets MinIO by default (path-style, presigned GET); LocalStack only with profile `localstack` /
  `ROTA_LOCALSTACK_TESTS=true`; no token in tests or CI; `verify_p23.ps1` passes on MinIO.
- **Part B:** `platform/compose/vector.yml` (pgvector, 127.0.0.1:5433); Spring AI BOM;
  `TransformersEmbeddingModel` (all-MiniLM-L6-v2 ONNX via `scripts/fetch-model.ps1`, SHA-256 in
  VERSIONS.md) + `PgVectorStore`; module `knowledge`, profile `rag`: `POST /api/knowledge/ingest`,
  `GET /api/knowledge/search?q=&k=`; corpus `fixtures/policies/` + `eval.json`.
- **Verify (`verify p24`):** static checks, compose config, model fetch, build + test;
  tests 1-3 (`KnowledgeRagApiTest`: ingest + search finds the policy, duplicate ingest adds no vectors,
  recall@5 >= 0.8 written to `docs/eval/rag-recall.json`); test 4 ArchUnit (no Spring AI in
  domain/application). Default profile unchanged; `verify p08` and `verify p23` stay green.

## P32 — Supply-chain admission and platform hardening (proposed; was P28 until 2026-12-14, P24 until 2026-12-10)

**Goal:** the cluster only runs what CI signed, and the GitOps controller holds minimal rights.

- **Admission policy** (sigstore policy-controller or Kyverno, resolved into VERSIONS.md): only images
  signed keyless by this repository's `release.yml` OIDC identity run in namespace `rota`; unsigned
  images are rejected.
- **Pod Security Admission:** `restricted` enforced on namespace `rota`.
- **Argo CD:** narrow the application controller to namespace `rota` (ADR 0007 known breadth), and
  enable Argo CD's own audit or notifications if useful.
- **Verify:** a signed image is admitted, an unsigned one is denied, and the P20 checks still pass.

## P25 — Spring AI layer without an external LLM

**Goal:** explanations and rule proposals in words, with no external model, no key and no account; every
answer validated and cited, every doubt refused. ADR 0013.

- **Module `ai`, profile `ai`** (brings `rag`): `ChatClient` + advisors (audit, retrieval over the P24
  store, guardrail); `rota.ai.mode` = `cassette` (CassetteChatModel, recorded answers keyed by prompt hash,
  miss = error) or `mcp-host` (the app only exposes tools and validates submissions).
- **Structured output:** `ExplanationReport`, `ConstraintProposal` against `docs/contracts/ai/*.schema.json`
  (networknt validator). Proposals are never applied.
- **Agent loop:** read-only tools getRoster, getScoreBreakdown, searchPolicies; max 5 steps; wall-clock budget.
- **Guardrails (fail closed):** injection in input and retrieved text, schema, citations in the corpus, no
  legal advice, no accusations, PII redaction; append-only audit log.
- **MCP server** on `/mcp`, loopback only: the read-only tools + `submitExplanation`.
- **REST:** `POST /api/ai/explain`, `POST /api/ai/propose-rule`.
- **Verify (`verify p25`):** static checks, model fetch, build + test; tests 1-7 (cassette determinism,
  injection in a policy, fabricated citation, loop budget, MCP over loopback, propose changes nothing,
  ArchUnit); eval `docs/eval/ai-eval.json` gates: injection block 1.0, schema validity 1.0, citation
  precision >= 0.9. Default profile unchanged.

## P29 — Scale & performance + release hygiene (proposed; was P25 until 2026-12-11)

**Goal:** known limits and a repeatable release, picking up items moved out of P18 and P19.

- **Benchmarks** (the original P18 scope): 1k/10k/100k-shift solves with recorded thresholds, and an
  HPA experiment for the API in kind.
- **Release hygiene** (dropped from the original P19): a versioning policy, `CHANGELOG.md`, and a
  release checklist script.
- **Verify:** the benchmarks meet the recorded thresholds, and the release checklist passes on a
  `v*` tag.

## P26 — LLM observability and eval export (self-hosted Langfuse)

**Goal:** see every AI interaction (steps, tools, guardrail decisions, latency) and the eval gates over
time, without an account and without exporting text. ADR 0014.

- `platform/compose/llmobs.yml`: langfuse-web, langfuse-worker, ClickHouse, Postgres, Redis; blobs in the
  existing MinIO; loopback ports; headless init. `dev-up.ps1 -Stack llmobs` refuses next to obs2, quality, kind.
- Profile `llmobs`: GenAI semantic-convention spans per AI interaction to Langfuse over OTLP (trace id =
  `X-Rota-Trace-Id`); LangSmith adapter disabled unless opted in with a key.
- `scripts/llm-eval-export.ps1`: `docs/eval/ai-eval.json` as Langfuse scores linked to a trace.
- **Verify (`verify p26`):** compose config; build + tests + ArchUnit; live smoke: minio + vector + llmobs +
  API (ai,llmobs), POST /api/ai/explain, the trace exists in Langfuse with a guardrail span and the eval
  scores attached; stacks stopped afterwards, volumes kept.

## P30 — Web image + ingress (proposed; was P26 until 2026-12-11, P22 until 2026-12-08)

**Goal:** the web demo runs in the cluster, behind one loopback entry point.

- **Web image:**
  - a `web/Dockerfile` (multi-stage, Next.js standalone output, non-root) on a Node base image
    resolved into VERSIONS.md;
  - `release.yml` builds, signs and attests it like the API image.
- **Chart:** `web.enabled=true` with the released tag. `NEXT_PUBLIC_API_BASE` is a build-time value,
  so this needs a decision: build per environment, or route same-origin through the gateway.
- **Entry point:** an Istio Gateway (P21) or a kind ingress, on 127.0.0.1, routing `/` to web and
  `/api` to the API. This also removes the CORS split.
- **Verify:** the P08 Playwright E2E runs against the in-cluster web and API.

## P27 — Close the stack gaps and prove the depth

**Goal:** an edge gateway, an anti-corruption layer, explicit concurrency, a performance gate and chaos
drills, plus one page that names the hard problems and their proofs. ADR 0016, ADR 0017.

- **A. Gateway** (`gateway/`, own main, profile `gateway`, 127.0.0.1:8088): Spring Cloud Gateway Server
  WebMVC (train 2025.1.5), Redis rate limit, size limit, security headers, circuit breaker without retry,
  correlation id. `scripts/run-gateway.ps1`.
- **B. ACL** (`acl/`): legacy HRX export (`fixtures/legacy/hr-roster.json`) -> domain; contract tests; the
  legacy model sealed by ArchUnit.
- **C. Concurrency** (profile `resilience` + BFF): virtual-thread fan-out (`rosters(ids)`), bounded
  platform-thread solver pool, ScopedValue request context, storage circuit breaker. No preview APIs
  (StructuredTaskScope is preview in JDK 27).
- **D. Perf** (`perf/`, Gatling, outside the reactor): solve, repair, read; `scripts/perf-test.ps1` ->
  `docs/perf/results.json`, p95 gate.
- **E. Chaos**: Kafka down mid-solve, Postgres down + breaker, duplicate storm, retry amplification 1
  (`scripts/chaos-*.ps1`).
- **F.** `docs/HARD-PROBLEMS.md`: ten problems, each with its proof path.
- **Verify (`verify p27`)**: build + tests + ArchUnit + gateway live smoke + perf gate + chaos drills.

## P28 — Showcase: README, coverage map, interview guide, demo, release notes

**Goal:** what a stranger sees first: a short, honest README, and one command that reproduces every claim.
ADR 0018. (The earlier "P28", supply-chain admission, is now P32. `CHANGELOG.md` moves here from P29.)

- **README.md** rewritten: the sick-call hook, five concrete bullets, three Windows commands with the RAM
  needed, one Mermaid diagram, a "Where to look" table, honest limits, CI/license/release badges; no
  version numbers (VERSIONS.md is linked).
- **Coverage:** `docs/coverage.json` (source) + `docs/COVERAGE.md`: one row per stack technology with phase,
  evidence paths and the verify that proves it; `scripts/check-coverage.ps1` fails on a missing path.
- **Docs:** `docs/interview.md` (20 questions, each with a file path), `docs/architecture.md` (context map,
  outbox to CDC to projections, saga, GitOps, observability), `docs/DEMO.md`, `CHANGELOG.md` (v1.0.0),
  ADR 0018 (what the project deliberately does not do).
- **Demo GIF:** the P08 sick-repair test writes frames to `docs/demo/frames/` (gitignored);
  `scripts/make-demo-gif.ps1` (dev-only, gifenc + upng-js from VERSIONS.md) writes
  `docs/demo/rota-demo.gif` under 2 MB.
- **Release:** `release.yml` also creates the GitHub Release with the tag's CHANGELOG section and both SBOMs
  (separate job, the only one with `contents: write`); cosign signing and SHA pins unchanged.
- **`scripts/verify-all.ps1`:** every registered phase in order, `dev-down.ps1 -Stack all` between phases
  (volumes kept), `docs/verify-all.json` + `docs/verify-all.md`.
- **Verify (`verify p28`)**: coverage check, README and doc link check, demo GIF exists (< 2 MB), changelog,
  release workflow checks + actionlint.

## P31 — Event-driven profiles in Kubernetes (proposed; was P27 until 2026-12-11, P23 until 2026-12-08)

**Goal:** decide and implement how the events, projection, search, jobs and saga profiles run in a
cluster (ADR 0007 kept them in compose).

- **Decide (ADR):** operators (Strimzi for Kafka, ECK for Elasticsearch, a MongoDB operator) versus
  managed services versus staying in compose, under the laptop memory budget.
- **Implement:** at least one end-to-end event path in the cluster (outbox → Kafka → projection),
  behind a values flag, off by default.
- **Verify:** the event round trip in the cluster, and the profile switches stay isolated.
