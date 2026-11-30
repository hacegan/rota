# Handoff — P11 Debezium CDC outbox routing (company Claude sandbox → local Windows)

Date: 2026-11-30. Status: **CODE_WRITTEN_UNVERIFIED**. Written by the company Claude sandbox.
Nothing was built, tested, run or committed; no git or docker command was run. P10 is DONE (see
STATE.md). Do not mark P11 DONE until `verify p11` exits 0 and p09/p10 stay green.

## Scope

- **Compose (one project `rota`):**
  - `platform/compose/connect.yml`:
    - `debezium/connect:3.0.0.Final` (VERSIONS.md), container `rota-connect`;
    - `127.0.0.1:8083:8083`;
    - `depends_on` kafka + postgres with `condition: service_healthy`;
    - healthcheck `curl /connectors`, no `version:` key, no secrets;
    - Connect state topics `rota_connect_{configs,offsets,statuses}` with replication factor 1.
  - `postgres.yml`: `command` with `wal_level=logical`, `max_wal_senders=10`,
    `max_replication_slots=10`. Volume `rota-pgdata` and port `127.0.0.1:5432` unchanged.
  - `kafka.yml`:
    - `name: rota` (was `rota-kafka`, so `depends_on` can resolve);
    - extra listener `DOCKER://kafka:29092` (compose network only); host listener unchanged.
- **Connector:** `platform/connect/outbox-connector.json` (flat config for
  `PUT /connectors/<name>/config`).
  - PostgresConnector settings:
    - `plugin.name=pgoutput`, `slot.name=rota_outbox`;
    - `publication.name=rota_outbox_publication`, `publication.autocreate.mode=filtered`;
    - `table.include.list=public.outbox`, `snapshot.mode=no_data`;
    - String key/value converters.
  - EventRouter SMT:
    - topic `rota.${routedByValue}.events` routed by `aggregate_type` (Roster → `rota.Roster.events`);
    - key `aggregate_id`, payload `payload`, event id `id`;
    - headers `eventId`, `eventType`, `aggregateType` (the poller's names).
  - DB host, port, name, user and password are `__POSTGRES_*__` placeholders.
- **`scripts/register-outbox-connector.ps1`:**
  - loads `.env` into memory and fills the placeholders (host `postgres`, port 5432 as seen from
    Connect);
  - PUTs `http://localhost:8083/connectors/rota-outbox/config`, then polls `/status` until the
    connector and its tasks are RUNNING;
  - exit 1 on HTTP error, FAILED or timeout; exit 2 on missing `.env`, missing config or
    unreachable Connect;
  - never prints the password.
- **Relay selection:**
  - `rota.outbox.relay=polling|cdc` (`OutboxRelayMode`, default `polling`; anything else fails
    startup);
  - `MessagingConfiguration.outboxPollingLoop` builds the loop disabled for `cdc`;
  - `application-events.properties` reads `ROTA_OUTBOX_RELAY`; `.env.example` documents it;
  - `run-api-postgres.ps1 -Events -Relay cdc`;
  - the poller's default topic is now `rota.Roster.events` (same as CDC; QUESTIONS U4);
  - the default profile is unchanged (no event beans).
- **Scripts:**
  - `dev-up.ps1 -Stack postgres|kafka|all|connect`:
    - always passes all three files and `up -d <services>`;
    - waits for health;
    - migrates the P10 `rota-kafka` project once with `docker compose -p rota-kafka ... down`,
      never `-v`.
  - `dev-down.ps1 -Stack postgres|kafka|connect|all`:
    - `all` runs `down`;
    - the other stacks run `rm -s -f <services>`; stopping postgres or kafka also removes
      connect;
    - never `-v`.
- **Tests:**
  - `bootstrap/CdcOutboxApiTest` (Testcontainers on one network: postgres with logical WAL,
    apache/kafka with listener `kafka:19092`, debezium/connect). It registers the repo's
    connector config once, then waits for RUNNING and an active slot.
    1. The PUT returns 200/201; connector and task are RUNNING; slot `rota_outbox` is active; the
       publication covers `public.outbox`.
    2. `rota.outbox.relay=cdc` → `OutboxPollingLoop.enabled()` is false. API solve leads to one
       record on `rota.Roster.events`: key = roster id, header `eventId` = outbox id, header
       `eventType` = RosterSolved. `published_at` stays null (proof it was not the poller).
    3. Three solves + one repair give one record per outbox row on the topic; no `eventId` occurs
       twice; topic records = outbox rows.
    4. An outbox write inside a rolled-back unit of work leaves no row. After a committed marker
       solve arrives on the topic, no record for the rolled-back key exists.
  - `messaging/OutboxRelayModeTest` (4, no Docker): parsing, default, unknown value, and cdc
    building the loop disabled.
  - ArchUnit tests unchanged. No Maven module depends on Debezium.
- **ADR 0003:** why CDC replaces polling, the costs, the fallback (pause the connector, set
  `rota.outbox.relay=polling`, duplicates absorbed by `eventId`, optional manual mark of
  already-streamed rows), and switching polling → cdc (drain first).
- **`scripts/verify_p11.ps1`** (registered as `p11`):
  - static checks: layout, compose, connector, relay, versions;
  - then docker, `compose config` with all three files, build, test;
  - reports: cdc, p10, archunit.

  It never starts or stops the stack and never registers a connector locally.

## What local must run

```powershell
git pull --rebase origin main        # after company Windows commits/pushes these files
# Docker Desktop must be running (Testcontainers)
pwsh -NoProfile -File scripts/verify.ps1 p09   # postgres.yml gained a command; checks unchanged
pwsh -NoProfile -File scripts/verify.ps1 p10   # polling relay unchanged
pwsh -NoProfile -File scripts/verify.ps1 p11   # first run pulls debezium/connect:3.0.0.Final
```

Then:

1. Record the exact outputs and exit codes in `.agent/STATE.md`.
2. Optional manual check:
   - Run `dev-up.ps1 -Stack connect`. The first run moves Kafka from project `rota-kafka`;
     `rota-postgres` restarts with logical WAL.
   - Run `register-outbox-connector.ps1`, then `run-api-postgres.ps1 -Events -Relay cdc`, then
     `POST /api/rosters/solve?fixture=mini`.
   - Read the topic:
     `docker exec rota-kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic rota.Roster.events --from-beginning --property print.headers=true`.
   - `dev-down.ps1 -Stack all`.
3. Failures:
   - Mechanical fixes are allowed:
     - the Testcontainers listener method name (T1);
     - Connect image env, healthcheck probe (T2);
     - a renamed connector option (T3);
     - `header.converter` (T4);
     - script plumbing and timeouts.
   - These go back to Opus:
     - routing, key or payload semantics;
     - test expectations;
     - a Connect / Kafka 4.4 protocol clash (T7, needs a version from Samet);
     - anything that would delete a volume or drop the slot.
4. Mark P11 DONE only if `verify p11` exits 0 and p09/p10 stay green.

## Expected result (predicted, not observed)

| Check | Prediction |
| --- | --- |
| p09 | Green; `postgres.yml` checks still match (image, port, volume, healthcheck) |
| p10 | Green; poller unchanged with the default `rota.outbox.relay=polling`; `kafka.yml` checks still match |
| p11 static checks, docker, config | OK |
| p11 build, test | OK if T1-T3 hold. CdcOutboxApiTest adds about 1-3 min (Connect startup, slot creation) |
| p11 cdc, p10, archunit | OK |

## Known risks

- **Debezium 3.0 option names** (T3) and the **image's env conventions** (T2): most likely to
  need a mechanical rename.
- **Testcontainers `withListener`** (T1) for the Connect → Kafka hop inside Docker.
- **Header format** through Connect's header converter (T4).
- **WAL retention** while Connect is stopped and the slot stays (T6).
- **Topic default changed** to `rota.Roster.events` (U4): nothing consumes the old topic yet.
- **Compose project migration** from `rota-kafka` (T8): one-time; the volume is kept.
- **ROADMAP:** P11 "CLI" was replaced by this scope (U1). The CLI needs a new slot after
  Validation.

## Changed files

Modified:

- `platform/compose/postgres.yml`: logical WAL `command`, project note
- `platform/compose/kafka.yml`: project `rota`, internal listener `kafka:29092`
- `messaging/src/main/java/dev/rota/messaging/MessagingConfiguration.java`: `rota.outbox.relay`
  gates the poller; default topic `rota.Roster.events`
- `bootstrap/src/main/resources/application-events.properties`: `rota.outbox.relay`, topic default
- `.env.example`: `ROTA_OUTBOX_RELAY`, topic default
- `scripts/dev-up.ps1`, `scripts/dev-down.ps1`: one project, `-Stack connect`, P10 migration
- `scripts/run-api-postgres.ps1`: `-Relay polling|cdc`
- `scripts/verify.ps1`: register `p11`
- `docs/plan/ROADMAP.md`: P11 row and section, with the reason; CLI references updated
- `.agent/STATE.md`, `.agent/HANDOFF.md`, `.agent/QUESTIONS.md`

New:

- `platform/compose/connect.yml`
- `platform/connect/outbox-connector.json`
- `scripts/register-outbox-connector.ps1`
- `scripts/verify_p11.ps1`
- `messaging/src/main/java/dev/rota/messaging/OutboxRelayMode.java`
- `messaging/src/test/java/dev/rota/messaging/OutboxRelayModeTest.java`
- `bootstrap/src/test/java/dev/rota/bootstrap/CdcOutboxApiTest.java`
- `docs/adr/0003-debezium-cdc-outbox.md`

Not changed: domain, application, persistence (code, migrations, tests), the other messaging
classes, ArchUnit tests, poms, VERSIONS.md, STACK.md, AGENTS.md, `.gitignore`, earlier verify
scripts, P10 tests.
