# Handoff — P15 publish-repair saga + compensation + Resilience4j (company Claude sandbox → local Windows)

Date: 2026-12-02. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, run or committed, and no git or docker command was run. P14 is DONE (see
STATE.md). Do not mark P15 DONE until `verify p15` exits 0 and `verify p08` stays green.

## What it does (profiles `postgres,events,saga`)

`POST /api/sagas/publish-repair?fixture=sick`:
1. validates the fixture (same 400 as `/api/rosters/repair`);
2. inserts `saga_instance` (RUNNING);
3. answers `202 {sagaId, status: RUNNING}` with `Location: /api/sagas/{id}`;
4. runs the saga on `sagaExecutor`.

Steps, each persisted in `saga_step` (RUNNING, then COMPLETED or FAILED):

| # | Step | Work | Compensation (only when completed and a later step fails) |
| --- | --- | --- | --- |
| 1 | LOAD_DOSSIER | read problem, published roster, sick call | nothing (read only) |
| 2 | VALIDATE_REPAIR | repair **behind the solver bulkhead**; reject hard != 0 or a changed pinned seat; hold pins | **release pins** (emptied, `pins_released_at`) |
| 3 | PERSIST_READ_MODEL | save roster (RosterRepository); upsert MongoDB `repair_dossiers` READY (**retry + breaker**) | dossier COMPENSATED (retry + breaker); roster kept |
| 4 | EMIT_ROSTER_REPAIRED | RosterRepaired to Kafka via EventSender, outbox JSON format (**retry + breaker**) | recorded only (a sent event cannot be retracted) |
| 5 | MARK_PUBLISHED | dossier PUBLISHED (retry + breaker) | — (last step) |

The saga ends COMPLETED, COMPENSATED, or COMPENSATION_FAILED. Nothing is ever deleted: no rows,
documents, fixtures or volumes.

`GET /api/sagas/{id}` returns the saga, the held or released pins, the error, and the steps in
order, each with its detail, error, compensation and timestamps.

Resilience4j settings are in `application-saga.properties` only:
- solver bulkhead: 1 concurrent call, no wait;
- retry: 3 attempts, 0.5 s apart;
- circuit breaker: count window 10, opens at 50% failures, stays open 30 s.

There is one breaker and one retry each for Kafka and MongoDB.

## Local verify

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p15
pwsh -NoProfile -File scripts/verify.ps1 p08
```

Docker must be running: `SagaApiTest` starts postgres, apache/kafka and mongo.

## Run locally

1. `dev-up.ps1 -Stack all`, then `-Stack mongodb`.
2. Run the jar with `--spring.profiles.active=postgres,events,saga`. `run-api-postgres.ps1` has no
   `-Saga` switch yet. MongoDB comes from `MONGODB_URI` (default `mongodb://localhost:27017`).

## Files

- New:
  - `persistence/src/main/resources/db/migration/V7__create_saga.sql`
  - `saga/pom.xml`
  - `saga/src/main/java/dev/rota/saga/`: `SagaConfiguration`, `Sagas`, `SagaStore`, `SagaStep`,
    `SagaView`, `SagaResilience`, `PublishRepairSaga`, `PublishRepairSteps`, `RepairSagaSteps`
  - `saga/src/test/java/dev/rota/saga/SagaResilienceTest.java`, `SagaArchitectureTest.java`
  - `bootstrap/src/main/java/dev/rota/bootstrap/SagaController.java`
  - `bootstrap/src/main/resources/application-saga.properties`
  - `bootstrap/src/test/java/dev/rota/bootstrap/SagaApiTest.java`
  - `scripts/verify_p15.ps1`
- Changed:
  - `pom.xml` (module `saga`), `bootstrap/pom.xml` (rota-saga)
  - `RotaConfiguration` (imports `SagaConfiguration`; fail-fast without postgres / events)
  - `ErrorResponse` (`saga_not_found`)
  - `persistence/.../EventPayloads.java` (public)
  - `DefaultProfileWiringTest` (no saga beans)
  - domain `ArchitectureTest` and `ApplicationArchitectureTest` (Resilience4j rule; application
    must not use the saga module)
  - `docs/contracts/openapi/rota.yaml`, `docs/plan/ROADMAP.md`, `scripts/verify.ps1` (p15)
  - `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md`

## Risks / UNVERIFIED (details: QUESTIONS.md P15)

- **S1:** Resilience4j 2.4.0 method names; the BOM must manage bulkhead, circuitbreaker and retry.
- **S6:** the saga executor makes Boot skip its `applicationTaskExecutor` under profile `saga`.
- Shortcuts, marked in code:
  - an interrupted saga stays RUNNING;
  - an emitted event is not retracted.
