-- P15: publish-repair saga (saga module, Spring profile "saga"). One saga_instance per run and one
-- saga_step row per step reached. A step row is updated in place as the step completes, fails or is
-- compensated, so the table is the step history. Compensation never deletes rows.

create table saga_instance (
    id               varchar(64)  primary key,
    saga_type        varchar(64)  not null,
    fixture          varchar(64)  not null,
    status           varchar(32)  not null
        check (status in ('RUNNING', 'COMPLETED', 'COMPENSATING', 'COMPENSATED', 'COMPENSATION_FAILED')),
    roster_id        varchar(64),
    -- Seats the saga holds pinned while it publishes, newline-separated (same form as
    -- roster.pinned_seat_ids). Compensation releases them: emptied, pins_released_at set.
    pinned_seat_ids  text         not null default '',
    pins_released_at timestamptz,
    error            text,
    created_at       timestamptz  not null,
    updated_at       timestamptz  not null
);

create table saga_step (
    saga_id        varchar(64)  not null references saga_instance (id),
    step           varchar(32)  not null,
    position       integer      not null check (position >= 1),
    status         varchar(32)  not null
        check (status in ('RUNNING', 'COMPLETED', 'FAILED', 'COMPENSATED', 'COMPENSATION_FAILED')),
    detail         text,
    error          text,
    compensation   text,
    started_at     timestamptz  not null,
    finished_at    timestamptz,
    compensated_at timestamptz,
    primary key (saga_id, step)
);
