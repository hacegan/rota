-- P12: CQRS read side, written only by the projection module (Spring profile "projection").
-- Both tables are derived data: they can be rebuilt by replaying the routed Kafka topics.

-- One denormalized row per roster, built from RosterSolved / RosterRepaired events.
create table read_roster (
    roster_id        varchar(64)  primary key,
    fixture          varchar(64)  not null,
    last_event_type  varchar(64)  not null,
    hard_score       bigint       not null,
    medium_score     bigint       not null,
    soft_score       bigint       not null,
    assigned_seats   integer,                   -- only RosterSolved carries it
    unassigned_seats integer      not null,
    changed_seat_ids jsonb,                     -- only RosterRepaired carries it
    last_event_id    uuid         not null,
    occurred_at      timestamptz  not null,     -- of the event the row reflects; older events never overwrite
    events_applied   integer      not null default 1 check (events_applied >= 1),
    updated_at       timestamptz  not null
);

-- Idempotent consumer: an event id is processed at most once (insert ... on conflict do nothing,
-- in the same transaction as the read_roster write).
create table processed_event (
    event_id     uuid         primary key,
    event_type   varchar(64)  not null,
    aggregate_id varchar(64)  not null,
    processed_at timestamptz  not null
);
