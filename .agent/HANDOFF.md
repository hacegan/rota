# Handoff — P14 async jobs: RabbitMQ + MongoDB dossier (company Claude sandbox → local Windows)

Date: 2026-12-02. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, run or committed, and no git or docker command was run. P13 is DONE (see
STATE.md). Do not mark P14 DONE until `verify p14` exits 0 and `verify p08` stays green.

## What it does

- `POST /api/jobs/solve?fixture=mini|tight` and `POST /api/jobs/repair?fixture=sick` (profile `jobs`):
  - validate the fixture (same 400s as `/api/rosters/*`);
  - write a QUEUED dossier to MongoDB `rota.jobs`;
  - publish the job id to RabbitMQ queue `rota.jobs`;
  - answer `202 {jobId, status: QUEUED}` with `Location: /api/jobs/{id}`.
- Consumer (`SimpleMessageListenerContainer`, prefetch 1, AUTO ack) → `JobProcessor.process(jobId)`:
  - **claim:** `findOneAndUpdate(_id, status=QUEUED, attempts<3)` → RUNNING, attempts+1. If nothing
    matches (duplicate, running, finished or unknown), the message is acked and skipped
    (`duplicatesSkipped`).
  - **run:** `SolveRoster` / `RepairSickCall`, the same use cases as the synchronous API.
  - **success:** SUCCEEDED, with rosterId, zone, score, assignments, unassigned, changes and finishedAt.
  - **failure, attempts < 3:** back to QUEUED with `error`, then throw → requeue → redelivery.
  - **failure on attempt 3:** FAILED, then `AmqpRejectAndDontRequeueException` → dead-lettered to
    `rota.jobs.dlq` (`x-dead-letter-exchange ""`).
- `GET /api/jobs/{id}` returns the dossier JSON (no `_id`), or 404 `job_not_found`.
  `GET /api/jobs/dlq` returns `{queue: rota.jobs.dlq, depth}`.
- `jobs` does not need `postgres`. With `postgres,jobs` the rosters also land in PostgreSQL
  (`postgres,events,jobs` would also emit the events).

## Local verify

```powershell
pwsh -NoProfile -File scripts/verify.ps1 p14
pwsh -NoProfile -File scripts/verify.ps1 p08
```

Docker must be running. The first run pulls `mongo:9.0.8` and `rabbitmq:4.4.1-management`.

`verify p14` checks:
- layout, compose, versions (against VERSIONS.md), job semantics, profile gating and the contract;
- `docker compose config` over all seven compose files;
- build and the full test run;
- the `JobsApiTest` / `DefaultProfileWiringTest` / `RosterApiTest` and ArchUnit reports, and that
  the ArchUnit rules exist.

## Dev stack

1. Add to `.env` (see `.env.example`): `RABBITMQ_DEFAULT_USER`, `RABBITMQ_DEFAULT_PASSWORD`.
   Optional: `RABBITMQ_HOST`, `RABBITMQ_PORT`, `MONGODB_URI`.
2. `pwsh -NoProfile -File scripts/dev-up.ps1 -Stack jobs`. This starts:
   - MongoDB on 127.0.0.1:27017;
   - RabbitMQ on 127.0.0.1:5672, UI at http://127.0.0.1:15672.
3. `pwsh -NoProfile -File scripts/run-api-postgres.ps1 -Jobs`. This also needs the postgres stack,
   as before. Without it, run the jar with `--spring.profiles.active=jobs`.
4. Stop with `dev-down.ps1 -Stack jobs` (volumes `rota-mongodata` and `rota-rabbitdata` are kept;
   never `-v`).

## Files

- New:
  - `jobs/pom.xml`
  - `jobs/src/main/java/dev/rota/jobs/` (`JobsConfiguration`, `Jobs`, `JobStore`, `JobQueue`, `JobProcessor`)
  - `jobs/src/test/java/dev/rota/jobs/JobsArchitectureTest.java`
  - `bootstrap/src/main/java/dev/rota/bootstrap/JobsController.java`
  - `bootstrap/src/main/resources/application-jobs.properties`
  - `bootstrap/src/test/java/dev/rota/bootstrap/JobsApiTest.java`
  - `platform/compose/mongodb.yml`, `platform/compose/rabbitmq.yml`
  - `scripts/verify_p14.ps1`
- Changed:
  - `pom.xml` (module `jobs`), `bootstrap/pom.xml` (rota-jobs)
  - `RotaConfiguration` (imports `JobsConfiguration`), `ErrorResponse` (`job_not_found`)
  - `DefaultProfileWiringTest` (no jobs beans in the default profile)
  - domain `ArchitectureTest` and `ApplicationArchitectureTest` (MongoDB and RabbitMQ rules)
  - `docs/contracts/openapi/rota.yaml`, `docs/plan/ROADMAP.md`
  - `.env.example`, `scripts/dev-up.ps1`, `scripts/dev-down.ps1`, `scripts/verify.ps1` (p14),
    `scripts/run-api-postgres.ps1` (`-Jobs`)
  - `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md`

## Risks / UNVERIFIED (details: QUESTIONS.md P14)

- **M1:** the MongoDB driver version comes from the Boot BOM (no pin).
- **M2:** the `mongosh` healthcheck.
- **M3:** Spring AMQP 4.2 API shapes, and DLQ routing via `AmqpRejectAndDontRequeueException`.
- **M4:** the RabbitMQ wait log line in `JobsApiTest`.
- Shortcuts, marked in code:
  - immediate retries with no back-off;
  - no lease for jobs stuck RUNNING after a crash;
  - no publisher confirms;
  - a MongoDB outage makes the consumer requeue in a hot loop.
- Existing `rota.yaml` YAML issue (M11), not changed.
