# ADR 0003 — Debezium CDC replaces the polling relay for the outbox

## Status

Proposed (P11, 2026-11-30). Becomes Accepted when the local machine marks P11 DONE.
Builds on ADR 0002 (transactional outbox, polling relay), which planned this step. ADR 0002's
poller stays as the fallback.

## Context

P10 writes every domain event to the `outbox` table in the same transaction as the roster, and an
in-process poller (`OutboxRelay`, `FOR UPDATE SKIP LOCKED`) publishes the rows. That works, but:
- each API instance polls the database every second, even when nothing happened;
- latency is up to one poll interval;
- publishing is tied to the API process: no API running, no events;
- the poller writes back (`published_at`, `attempts`), which adds load to the business database.

PostgreSQL already records every committed insert in its write-ahead log. Debezium can read that log
through logical replication and turn outbox inserts into Kafka records, without touching the table.

## Decision

**Debezium (Kafka Connect) publishes the outbox from the WAL. The poller stays as a fallback.**

1. PostgreSQL runs with `wal_level=logical` (plus `max_wal_senders`, `max_replication_slots`).
2. A Kafka Connect worker with the Debezium PostgreSQL connector (`debezium/connect`,
   `platform/compose/connect.yml`) runs the connector in `platform/connect/outbox-connector.json`:
   - `plugin.name=pgoutput` (built into PostgreSQL, no server plugin to install);
   - replication slot `rota_outbox`, publication `rota_outbox_publication` created by the connector
     with `publication.autocreate.mode=filtered`, covering only `table.include.list=public.outbox`;
   - `snapshot.mode=no_data`: no initial copy of existing rows, only changes after the slot exists.
3. The outbox **EventRouter** SMT turns each inserted row into one record:
   - topic routed by `aggregate_type`: `rota.${routedByValue}.events` → `rota.Roster.events`;
   - key = `aggregate_id` (per-roster ordering, same as the poller);
   - value = the `payload` jsonb column as a string (StringConverter, no envelope);
   - headers `eventId` (= outbox `id`), `eventType`, `aggregateType`: the same names the poller
     sets, so consumers deduplicate on `eventId` regardless of the relay.
4. The application chooses the relay with `rota.outbox.relay`:
   - `polling` (default): P10 behaviour;
   - `cdc`: the `OutboxPollingLoop` is built disabled, so a row is never published by both.

   Writing rows is identical in both modes; the default profile still emits nothing.
5. The poller's default topic becomes `rota.Roster.events`, the topic CDC routes Roster events to,
   so switching relays never moves consumers.

Only committed transactions reach the WAL stream, so a rolled-back roster write never produces an
event (tested). Delivery stays **at-least-once** (Connect may replay after a crash before its
offset commit); consumers keep deduplicating on `eventId`.

## Why CDC instead of polling

- No polling queries and no write-back on the business database; the slot reads the WAL.
- Latency is the replication delay, not a poll interval.
- Publishing no longer depends on an API instance running; any number of API instances can write.
- The outbox contract (table, columns, payload) is unchanged, so this is a relay swap, as ADR 0002
  planned.

Costs: one more service (Kafka Connect) to run; a replication slot retains WAL while Connect is
down (disk grows until it resumes); connector configuration to maintain.

## How to fall back to polling

The fallback needs no code change and no migration:

1. Pause or delete the connector (`PUT /connectors/rota-outbox/pause` or `DELETE /connectors/rota-outbox`).
2. Run the API with `rota.outbox.relay=polling` (`run-api-postgres.ps1 -Events` without `-Relay cdc`).
3. The poller publishes every row with `published_at is null`. Under CDC that column is never set,
   so rows CDC already published are **published again**. Consumers see duplicates, which the
   `eventId` dedup absorbs. To avoid the re-send, an operator first marks the rows CDC has
   published (for example, rows with `occurred_at` before the time CDC was stopped). This is a
   manual, reviewed step, not automated.
4. If CDC is abandoned for good, drop the replication slot (`pg_drop_replication_slot('rota_outbox')`)
   so PostgreSQL stops retaining WAL. Not needed for a temporary fallback.

Switching from polling to CDC: let the poller drain (no rows with `published_at is null`), set
`rota.outbox.relay=cdc`, then register the connector. With `snapshot.mode=no_data`, rows written
before the slot existed are not streamed; draining first ensures none are left behind.

## Consequences

- Local stack: postgres, kafka and connect form one compose project (`rota`) so `connect` can wait
  for both healthchecks; `dev-up.ps1 -Stack connect` starts all three.
- Kafka gets an internal listener (`kafka:29092`) for Connect; host clients keep `localhost:9092`.
- The database password reaches Connect only in the connector config built from `.env` by
  `scripts/register-outbox-connector.ps1`. It is stored in Connect's config topic (local only).
- `published_at` / `attempts` stay in the table; under CDC they are unused. Outbox retention is
  still open (a cleanup job; CDC does not need the rows after they are streamed).

## Rejected alternatives

- **Keep only the poller**: works, but keeps the polling load, latency and coupling to the API
  process described above.
- **CDC with `snapshot.mode=initial`**: would republish every historical outbox row when the
  connector starts, including rows the poller already sent.
- **Debezium Server or the embedded engine instead of Kafka Connect**: avoids Connect, but adds a
  new runtime or Debezium libraries in the Java app; Connect is the standard deployment and keeps
  the application free of Debezium dependencies.
- **CDC and poller at the same time**: guarantees duplicates; the relay property makes the choice
  explicit.
