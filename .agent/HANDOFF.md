# Handoff — P10 Transactional outbox + Kafka (company Claude sandbox → local Windows)

Date: 2026-11-30. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, run or committed; no git or docker command was run. P09 is DONE (see
STATE.md). Do not mark P10 DONE until `verify p10` exits 0 and p08/p09 stay green.

## Scope

- **Local Kafka:** `platform/compose/kafka.yml`.
  - `apache/kafka:4.4.0` (VERSIONS.md), single-node KRaft (broker + controller), no ZooKeeper.
  - `127.0.0.1:9092:9092`, advertised `localhost:9092`.
  - Named volume `rota-kafkadata`, healthcheck `kafka-broker-api-versions.sh`.
  - Own project `name: rota-kafka`, container `rota-kafka`, no `version:` key, no secrets.
- **Migration V5** `outbox`:
  - columns `id uuid pk`, `aggregate_type`, `aggregate_id`, `event_type`, `payload jsonb`,
    `occurred_at timestamptz`, `published_at timestamptz null`, `attempts int default 0 >= 0`;
  - partial index `outbox_unpublished_idx (occurred_at, id) where published_at is null`.
- **Domain:** sealed `DomainEvent` (aggregateType, aggregateId, eventType, occurredAt); records
  `RosterSolved` and `RosterRepaired` (the latter carries `changedSeatIds`). No framework imports.
- **Application:**
  - ports `DomainEventPort` (`emit`, `discard()`) and `UnitOfWork` (`run(Supplier)`, `direct()`);
  - `SolveRoster` / `RepairSickCall` run "save roster + emit event" inside `unitOfWork.run`;
  - a failing emit means nothing is committed;
  - the 3-argument constructors remain and use `direct()` + `discard()`.
- **Persistence:**
  - `TransactionalUnitOfWork` (TransactionTemplate on `rotaTransactionManager`; nested
    repository templates join).
  - `OutboxEventWriter` (`DomainEventPort`):
    - JDBC insert `cast(? as jsonb)` in the current transaction;
    - throws `IllegalStateException` when no transaction is active;
    - `@Profile("events")`.
  - `EventPayloads`: JSON envelope + fields.
  - `PersistenceConfiguration` gains both beans.
- **Module `messaging`** (`dev.rota.messaging`; main code depends only on spring-jdbc + spring-kafka):
  - `OutboxRecord`, `EventSender`.
  - `KafkaEventSender`: key = aggregateId, value = payload, headers eventId/eventType/aggregateType;
    waits for the ack.
  - `OutboxRelay.publishBatch()`: one transaction that
    - selects `... where published_at is null order by occurred_at, id limit ? for update skip locked`;
    - sends each row, then sets `published_at = now()`;
    - on the first failure, does `attempts + 1` and stops the batch.
  - `OutboxPollingLoop`: SmartLifecycle, single-thread scheduler, drains full batches.
  - `MessagingConfiguration` (`@Profile("events")`): producer `acks=all`, idempotent, bounded
    `max.block.ms`; properties `rota.kafka.*`, `rota.events.topic`, `rota.outbox.*`.
- **Bootstrap:**
  - `RotaConfiguration` imports `MessagingConfiguration` and wires:

    | Profile | Storage / unit of work | Events |
    | --- | --- | --- |
    | default | in-memory, `UnitOfWork.direct()` | discarded |
    | `postgres` | PostgreSQL, `TransactionalUnitOfWork` | discarded |
    | `postgres,events` | PostgreSQL, `TransactionalUnitOfWork` | outbox writer + relay |
    | `events` alone | — | fails at startup |

  - `application-events.properties`.
  - Use cases receive `UnitOfWork`, `DomainEventPort` and a `Clock` bean.
- **Scripts:**
  - `dev-up.ps1` / `dev-down.ps1 -Stack postgres|kafka|all`. The default `postgres` is P09
    behaviour. `down` never gets `-v`; both volumes are kept.
  - `run-api-postgres.ps1 -Events` (profiles `postgres,events`; reads optional
    `KAFKA_BOOTSTRAP_SERVERS` / `ROTA_EVENTS_TOPIC` from `.env`).
  - `.env.example` gains those two non-secret defaults.
- **Tests:**
  - `domain/DomainEventTest` (3) and `application/EventEmissionTest` (4): order
    begin/save/emit/commit, event values, emit failure means no commit, legacy constructors.
  - `persistence/OutboxTransactionTest` (Testcontainers postgres, 4) — **test 1**:
    - solve writes the roster and one unpublished outbox row (attempts 0, payload eventId = id);
    - repair payload has `changedSeatIds`;
    - an exception after both writes rolls back both;
    - the writer refuses to run outside a transaction.
  - `messaging/OutboxRelayKafkaTest` (Testcontainers postgres + apache/kafka, 4):
    - **test 2**: relay publishes, a consumer receives key/header/payload, and the row is marked;
    - **test 3**: a producer on a closed port gives BatchResult(0,1); the roster still exists,
      the row is unpublished with attempts 1; the real relay then publishes it, and it is consumed
      once;
    - **test 4a**: deterministic SKIP LOCKED. Relay A holds 3 rows locked mid-send, and relay B
      publishes only the other 3.
    - **test 4b**: 4 concurrent pollers over 30 rows publish 30 total, and each eventId is
      consumed exactly once.
  - `messaging/MessagingArchitectureTest` (2): no other Rota module, no Timefold or JPA.
  - `bootstrap/EventsProfileApiTest` (2): the event port is the outbox writer; API solve leads to
    an outbox row, a Kafka record and the row marked published.
  - `bootstrap/PostgresProfileApiTest` +1: `postgres` alone writes no outbox row.
  - `bootstrap/DefaultProfileWiringTest` +1: no outbox writer, relay, poller or KafkaTemplate.
  - ArchUnit: `domainMustNotDependOnKafka`, `applicationMustNotDependOnKafka`; application must
    not depend on `dev.rota.messaging`.
- **ADR 0002:** polling outbox now, Debezium CDC (Outbox Event Router) later on the same table.
- **`scripts/verify_p10.ps1`:**
  - Static checks: layout, compose (KRaft, tag, port, volume, healthcheck, no `version:`,
    dev-up/down handle kafka.yml, no `-v`), migration + SKIP LOCKED, profile gating, versions
    (spring-kafka, testcontainers(-kafka), image constants).
  - Then: docker, `compose config` for both files, build, test.
  - Reports: outbox, relay, wiring, archunit.
  - Registered as `p10`. It never starts or stops a compose stack.

## What local must run

```powershell
git pull --rebase origin main        # after company Windows commits/pushes these files
# Docker Desktop must be running (Testcontainers)
pwsh -NoProfile -File scripts/verify.ps1 p08   # default profile unchanged
pwsh -NoProfile -File scripts/verify.ps1 p09   # postgres profile unchanged (dev-up/down defaults)
pwsh -NoProfile -File scripts/verify.ps1 p10   # first run pulls apache/kafka:4.4.0
```

Then:

1. Record the exact outputs and exit codes in `.agent/STATE.md`.
2. Optional manual check:
   - `dev-up.ps1 -Stack all`, then `run-api-postgres.ps1 -Events`, then
     `POST /api/rosters/solve?fixture=mini`.
   - Read the topic:
     `docker exec rota-kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic rota.roster-events --from-beginning`.
   - `dev-down.ps1 -Stack all`.
3. Failures:
   - Mechanical fixes are allowed:
     - the testcontainers-kafka artifact or class name (QUESTIONS.md R1);
     - compose Kafka env or volume path (R5);
     - test timeouts (R8);
     - moved imports, script plumbing.
   - These go back to Opus:
     - a kafka-clients version clash (R2, needs a version from Samet);
     - JDBC not joining the JPA transaction (R4);
     - any change to test expectations, the schema or the relay semantics.
4. Mark P10 DONE only if `verify p10` exits 0 and p08/p09 stay green.

## Expected result (predicted, not observed)

| Check | Prediction |
| --- | --- |
| p08 | Green; the default profile has no event beans and keeps the in-memory store |
| p09 | Green; dev-up/down default to `-Stack postgres`; `PostgresProfileApiTest` +1 test |
| p10 static checks, docker, config | OK |
| p10 build, test | OK if R1/R2 hold. About 30-90 s extra for the Kafka containers and the Spring contexts |
| p10 outbox, relay, wiring, archunit | OK |

## Known risks

- **spring-kafka 4.2.0 vs Boot 4.1.2-managed kafka-clients** (R2): the most likely build or
  runtime break. Needs a version decision by Samet, not a guess.
- **testcontainers-kafka 2.0.5 artifact and `org.testcontainers.kafka.KafkaContainer`** (R1).
- **JDBC + JPA in one transaction** (R4); the rollback test guards it.
- **apache/kafka volume ownership** (R5): may need the mount moved to the image's own log dir.
- **At-least-once delivery** (S4): duplicates are possible after a crash between send and commit.
- **Outbox retention:** rows are never deleted in P10.
- **ROADMAP:** P10 "Validation" was replaced by this scope (S1). Validation needs a new slot
  before P11 CLI.

## Changed files

Modified:

- `pom.xml`: module `messaging` (before `bootstrap`)
- `.env.example`: optional `KAFKA_BOOTSTRAP_SERVERS`, `ROTA_EVENTS_TOPIC`
- `application/src/main/java/dev/rota/application/SolveRoster.java`, `RepairSickCall.java`:
  unit of work + event emission; legacy constructors kept
- `application/src/test/java/dev/rota/application/ApplicationArchitectureTest.java`: Kafka rule,
  messaging package
- `domain/src/test/java/dev/rota/domain/ArchitectureTest.java`: Kafka rule
- `persistence/pom.xml`: `spring-jdbc`
- `persistence/src/main/java/dev/rota/persistence/PersistenceConfiguration.java`:
  `TransactionalUnitOfWork`, `OutboxEventWriter` (`@Profile("events")`)
- `bootstrap/pom.xml`: `rota-messaging`; test `testcontainers-kafka` 2.0.5
- `bootstrap/src/main/java/dev/rota/bootstrap/RotaConfiguration.java`: profile wiring for ports,
  imports `MessagingConfiguration`
- `bootstrap/src/test/java/dev/rota/bootstrap/DefaultProfileWiringTest.java`,
  `PostgresProfileApiTest.java`: +1 test each
- `scripts/dev-up.ps1`, `scripts/dev-down.ps1`: `-Stack postgres|kafka|all`
- `scripts/run-api-postgres.ps1`: `-Events`
- `scripts/verify.ps1`: register `p10`
- `docs/plan/ROADMAP.md`: P10 row and section, with the reason for the change
- `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md`

New:

- `platform/compose/kafka.yml`
- `persistence/src/main/resources/db/migration/V5__create_outbox.sql`
- `domain/src/main/java/dev/rota/domain/`: `DomainEvent.java`, `RosterSolved.java`, `RosterRepaired.java`
- `domain/src/test/java/dev/rota/domain/DomainEventTest.java`
- `application/src/main/java/dev/rota/application/`: `DomainEventPort.java`, `UnitOfWork.java`
- `application/src/test/java/dev/rota/application/EventEmissionTest.java`
- `persistence/src/main/java/dev/rota/persistence/`: `TransactionalUnitOfWork.java`,
  `EventPayloads.java`, `OutboxEventWriter.java`
- `persistence/src/test/java/dev/rota/persistence/OutboxTransactionTest.java`
- `messaging/pom.xml`
- `messaging/src/main/java/dev/rota/messaging/`: `OutboxRecord.java`, `EventSender.java`,
  `KafkaEventSender.java`, `OutboxRelay.java`, `OutboxPollingLoop.java`, `MessagingConfiguration.java`
- `messaging/src/test/java/dev/rota/messaging/`: `OutboxRelayKafkaTest.java`, `MessagingArchitectureTest.java`
- `bootstrap/src/main/resources/application-events.properties`
- `bootstrap/src/test/java/dev/rota/bootstrap/EventsProfileApiTest.java`
- `docs/adr/0002-transactional-outbox-polling.md`
- `scripts/verify_p10.ps1`

Not changed: solver, web, e2e, fixtures, VERSIONS.md, STACK.md (already lists Kafka), AGENTS.md,
`.gitignore`, `platform/compose/postgres.yml`, `application-postgres.properties`, earlier verify scripts.
