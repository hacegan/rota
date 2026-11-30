# ADR 0002 — Transactional outbox with a polling relay now, Debezium CDC later

## Status

Proposed (P10, 2026-11-30). Becomes Accepted when the local machine marks P10 DONE.

## Context

From P10 the API announces roster changes (`RosterSolved`, `RosterRepaired`) on Kafka. A roster is
stored in PostgreSQL (P09). Writing the roster and then sending to Kafka from the same request is a
**dual write**: if Kafka is down or the process dies between the two steps, the database and the
event stream disagree (a roster with no event, or an event for a roster that was rolled back).

Constraints:
- The default profile (in-memory, P06-P08 E2E) must not change; events are opt-in (profile `events`).
- Domain and application stay framework-free (ArchUnit): no Spring, Timefold, JPA or Kafka.
- Local stack only: one PostgreSQL, one single-node KRaft Kafka (no ZooKeeper, no Kafka Connect).

## Decision

**Transactional outbox, published by a polling relay.**

1. Domain events are pure records (`RosterSolved`, `RosterRepaired`, sealed `DomainEvent`).
2. The application emits them through a port (`DomainEventPort`) inside a `UnitOfWork`; the
   use case saves the roster and emits the event in one unit.
3. Under profile `events`, the persistence adapter `OutboxEventWriter` inserts the event into the
   `outbox` table (V5) **in the same database transaction** as the roster rows. It refuses to run
   without an active transaction. Either both commit or neither does.
4. The `messaging` module's `OutboxRelay` polls
   `select ... from outbox where published_at is null order by occurred_at, id limit n for update skip locked`,
   publishes each row to Kafka (key = roster id, headers eventId/eventType/aggregateType, acks=all,
   idempotent producer), then sets `published_at`. On a failed send it increments `attempts`,
   leaves the row unpublished and stops the batch. `SKIP LOCKED` lets several relay instances run
   without publishing a row twice.

Delivery is **at-least-once**: a crash after the broker ack but before the commit republishes the
row. Consumers deduplicate on `eventId` (= outbox row id).

## Later: Debezium CDC on the same table

When a Kafka Connect cluster exists, a Debezium PostgreSQL connector with the Outbox Event Router
can read the **same `outbox` table** from the WAL instead of polling. Producers do not change
(still one insert per event in the business transaction); only the relay is swapped:
- disable the poller (`rota.outbox.polling-enabled=false`);
- configure the connector to route on `aggregate_type`, key on `aggregate_id`, payload = `payload`,
  event id = `id`;
- `published_at` / `attempts` stay but are unused by CDC; a cleanup job can delete old rows.

The `messaging` module depends on no other Rota module (ArchUnit `MessagingArchitectureTest`), so
removing it does not touch domain, application or persistence.

## Consequences

- No dual write: Kafka down never loses or blocks a roster write; events wait in the outbox.
- Extra latency up to one poll interval (default 1 s) and extra DB load from polling (one query
  on the partial index `outbox_unpublished_idx` per interval).
- The outbox grows; published rows need a retention job (not in P10).
- Consumers must be idempotent (at-least-once).
- Ordering per roster comes from the Kafka key within one relay; with several relays running,
  cross-batch ordering is best-effort. Today each roster write produces exactly one event.

## Rejected alternatives

- **Send to Kafka inside the request, after commit**: dual write; a crash or Kafka outage between
  commit and send loses the event.
- **Kafka transactions / XA with the database**: no shared transaction manager between
  PostgreSQL and Kafka without XA; heavy and fragile for a local stack.
- **Debezium CDC now**: needs Kafka Connect, connector config and logical replication on the
  local PostgreSQL; out of scope for P10. Kept as the planned next step, reusing the same table.
