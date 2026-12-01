# Handoff — P12 CQRS read model + Redis cache + idempotent consumer (company Claude sandbox → local Windows)

Date: 2026-12-01. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, run or committed; no git or docker command was run. P11 is DONE (see
STATE.md). Do not mark P12 DONE until `verify p12` exits 0 and p08/p11 stay green.

## Scope

- **Migration V6** (`persistence/.../V6__create_read_model.sql`):
  - `read_roster`: roster_id pk, fixture, last_event_type, hard/medium/soft score,
    assigned_seats (nullable), unassigned_seats, changed_seat_ids jsonb, last_event_id uuid,
    occurred_at, events_applied, updated_at;
  - `processed_event`: event_id uuid **primary key**, event_type, aggregate_id, processed_at.
- **Module `projection`** (`dev.rota.projection`, depends on no other Rota module):
  - `ReadRosterStore` (JdbcTemplate + TransactionTemplate). `apply(eventId, eventType, payload)`
    runs in one transaction:
    - `insert into processed_event ... on conflict (event_id) do nothing returning ...`; no row
      returned means a duplicate, and nothing else runs;
    - otherwise, for RosterSolved / RosterRepaired, upsert `read_roster`. It only overwrites when
      the event is not older than the stored row, and keeps `assigned_seats` across a repair.

    The payload is parsed by PostgreSQL (`->>`). `findJson(id)` builds the API JSON with
    `jsonb_build_object`.
  - `ReadRosterCache` (StringRedisTemplate):
    - key `rota:read-roster:<id>`, `set` with TTL, `delete`;
    - Redis errors are logged and become a miss or a no-op.
  - `ReadRosters`:
    - `find(id)`: cache-aside; misses are not cached;
    - `onEvent(...)`: `apply`, then evict when it was a new RosterRepaired (after commit).
  - `ProjectionListener`: spring-kafka `MessageListener`. It reads the `eventId` / `eventType`
    headers (quotes stripped, falling back to the payload) and skips tombstones.
  - `ProjectionConfiguration` (`@Profile("projection")`):
    - `LettuceConnectionFactory` / `StringRedisTemplate`;
    - `KafkaMessageListenerContainer` on pattern `rota[.].+[.]events`, AckMode.RECORD, earliest,
      no auto-commit, `metadata.max.age.ms=5000`.

    Properties: `rota.redis.host/port`, `rota.projection.cache-ttl` (PT10M),
    `rota.projection.group-id`, `rota.projection.topic-pattern`, `rota.kafka.bootstrap-servers`.
  - pom: spring-kafka 4.2.0; spring-jdbc, spring-data-redis and lettuce-core Boot-managed (V1).
- **Bootstrap:**
  - `ReadRosterController` `GET /api/read/rosters/{id}` (`@Profile("projection")`). It returns
    the JSON as-is; 404 goes through `RosterNotFoundException` → `roster_not_found`.
  - `RotaConfiguration` imports `ProjectionConfiguration`; `projection & !postgres` fails at
    startup.
  - `application-projection.properties`.
  - pom: `rota-projection`.
- **Contract:** `rota.yaml` path `/api/read/rosters/{id}` (`getReadRoster`) and schema `ReadRoster`.
- **Compose:** `platform/compose/redis.yml`:
  - `redis:8.12.0` (VERSIONS.md), container `rota-redis`, `127.0.0.1:6379:6379`;
  - volume `rota-redisdata`, AOF on, healthcheck `redis-cli ping`;
  - project `rota`, no `version:`, no password.
- **Scripts:**
  - `dev-up.ps1 -Stack redis`, `dev-down.ps1 -Stack redis`. Both now pass all four compose files;
    `dev-down -Stack all` stops Redis too; never `-v`.
  - `run-api-postgres.ps1 -Projection`.
  - `.env.example`: `REDIS_HOST`, `REDIS_PORT`.
- **Tests:**
  - `bootstrap/ProjectionApiTest` (Testcontainers postgres:19.0, apache/kafka:4.4.0,
    redis:8.12.0; profiles `postgres,projection`; events produced straight to
    `rota.Roster.events`, one partition, in the EventPayloads format with headers):
    1. GET is 404 first; after a RosterSolved it returns 200 with the fields (eventsApplied 1).
    2. The same event twice + a marker: processed_event has one row and events_applied = 1.
    3. The first GET fills Redis (TTL > 0). The row is changed in the database; the second GET
       still returns the cached JSON (cache hit).
    4. GET caches; a RosterRepaired is processed; the key disappears; GET shows RosterRepaired,
       changedSeatIds, kept assignedSeats, eventsApplied 2.
  - `DefaultProfileWiringTest` +1: no ReadRosters, listener container, RedisConnectionFactory or
    ReadRosterController.
  - ArchUnit: `domainMustNotDependOnRedis`, `applicationMustNotDependOnRedis`; application must not
    depend on `dev.rota.projection`; new `projection/ProjectionArchitectureTest`.
- **`scripts/verify_p12.ps1`** (registered as `p12`):
  - static checks: layout, compose, migration + idempotency, profile, contract, versions;
  - then docker, `compose config` with all four files, build, test;
  - reports: projection, wiring, archunit (domain, application, persistence, messaging,
    projection), plus a static check that the archunit rules exist.

## What local must run

```powershell
git pull --rebase origin main        # after company Windows commits/pushes these files
# Docker Desktop must be running (Testcontainers)
pwsh -NoProfile -File scripts/verify.ps1 p08   # default profile unchanged (E2E)
pwsh -NoProfile -File scripts/verify.ps1 p11   # CDC unchanged; dev-up/down now pass redis.yml too
pwsh -NoProfile -File scripts/verify.ps1 p12   # first run pulls redis:8.12.0
```

Then:

1. Record the exact outputs and exit codes in `.agent/STATE.md`.
2. Optional manual check:
   - `dev-up.ps1 -Stack all`, then `dev-up.ps1 -Stack redis`, then
     `run-api-postgres.ps1 -Events -Projection`.
   - `POST /api/rosters/solve?fixture=mini`, then `GET /api/read/rosters/<id>` (eventually 200).
   - `dev-down.ps1 -Stack all`.
3. Failures:
   - Mechanical fixes are allowed:
     - a missing Boot-managed version (V1, but the numbers come from Samet);
     - the Redis readiness log line (V7);
     - moved imports, script plumbing.
   - These go back to Opus:
     - Boot auto-configuring Redis in the default profile (V3);
     - SQL or transaction semantics;
     - test expectations, cache or eviction behaviour.
4. Mark P12 DONE only if `verify p12` exits 0 and p08/p11 stay green.

## Expected result (predicted, not observed)

| Check | Prediction |
| --- | --- |
| p08 | Green; the default profile has no projection beans |
| p11 | Green; CDC unchanged |
| p12 static checks, docker, config | OK |
| p12 build, test | OK if V1-V4 hold. ProjectionApiTest adds about 30-60 s (Redis + Spring context) |
| p12 projection, wiring, archunit, archrules | OK |

## Known risks

- **Boot-managed Redis client versions** (V1) and **possible Boot Redis auto-config** (V3).
- **spring-kafka listener-container wiring by hand** (V4): if the container does not start as a
  bean, the tests time out waiting for processed_event.
- **Stale cache window** (W8): a read racing a repair commit can re-cache old JSON until the TTL
  expires.
- **Read side is eventually consistent:** 404 until the event is projected.
- **ROADMAP:** P12 "Export" was replaced by this scope (W1). Export needs a new slot.

## Changed files

Modified:

- `pom.xml`: module `projection` (before `bootstrap`)
- `.env.example`: `REDIS_HOST`, `REDIS_PORT`
- `domain/src/test/java/dev/rota/domain/ArchitectureTest.java`: Redis rule
- `application/src/test/java/dev/rota/application/ApplicationArchitectureTest.java`: Redis rule,
  projection package
- `bootstrap/pom.xml`: `rota-projection`
- `bootstrap/src/main/java/dev/rota/bootstrap/RotaConfiguration.java`: import
  `ProjectionConfiguration`, fail-fast bean
- `bootstrap/src/test/java/dev/rota/bootstrap/DefaultProfileWiringTest.java`: +1 test
- `docs/contracts/openapi/rota.yaml`: read endpoint + `ReadRoster`
- `scripts/dev-up.ps1`, `scripts/dev-down.ps1`: `-Stack redis`, `redis.yml`
- `scripts/run-api-postgres.ps1`: `-Projection`
- `scripts/verify.ps1`: register `p12`
- `docs/plan/ROADMAP.md`: P12 row and section, with the reason
- `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md`

New:

- `persistence/src/main/resources/db/migration/V6__create_read_model.sql`
- `projection/pom.xml`
- `projection/src/main/java/dev/rota/projection/`: `ProjectionConfiguration.java`,
  `ProjectionListener.java`, `ReadRosterCache.java`, `ReadRosterStore.java`, `ReadRosters.java`
- `projection/src/test/java/dev/rota/projection/ProjectionArchitectureTest.java`
- `bootstrap/src/main/java/dev/rota/bootstrap/ReadRosterController.java`
- `bootstrap/src/main/resources/application-projection.properties`
- `bootstrap/src/test/java/dev/rota/bootstrap/ProjectionApiTest.java`
- `platform/compose/redis.yml`
- `scripts/verify_p12.ps1`

Not changed: messaging, persistence code, earlier migrations, connect/kafka/postgres compose files,
VERSIONS.md, STACK.md, AGENTS.md, earlier verify scripts, P09-P11 tests.
