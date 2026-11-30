-- Transactional outbox (P10, ADR 0002). A row is inserted in the same transaction as the change
-- it describes (OutboxEventWriter). The relay (messaging module) polls unpublished rows with
-- FOR UPDATE SKIP LOCKED, publishes to Kafka, then sets published_at; failures increment attempts.
-- A later Debezium CDC connector can read the same table instead of the poller.

create table outbox (
    id             uuid         primary key,
    aggregate_type varchar(64)  not null,
    aggregate_id   varchar(64)  not null,
    event_type     varchar(64)  not null,
    payload        jsonb        not null,
    occurred_at    timestamptz  not null,
    published_at   timestamptz,
    attempts       integer      not null default 0 check (attempts >= 0)
);

-- Unpublished rows in publish order: the relay's
-- "where published_at is null order by occurred_at limit n for update skip locked".
create index outbox_unpublished_idx on outbox (occurred_at, id) where published_at is null;
