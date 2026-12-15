-- Signed commands that set a clinic account's password on the clinic's servers (delivered with the heartbeat).
-- The password hash lives only inside the signed payload and is wiped (payload/signature set to null) as soon as the
-- command is finished: applied by every active server, replaced by a newer one, expired, or the clinic deleted.
create table clinic_access_command (
    id            uuid        primary key,
    clinic_id     uuid        not null references clinic (id),
    account       varchar(20) not null check (account in ('OWNER', 'VENDOR_SUPPORT')),
    key_id        varchar(64) not null,
    payload       bytea,
    signature     bytea,
    issued_at     timestamptz not null,
    issued_by     uuid        not null,
    expires_at    timestamptz not null,
    superseded_at timestamptz,
    completed_at  timestamptz,
    wiped_at      timestamptz,
    check ((payload is null) = (signature is null)),
    check ((payload is null) = (wiped_at is not null))
);

-- At most one open command per clinic account: a new one replaces (supersedes) the previous one.
create unique index ux_clinic_access_command_open on clinic_access_command (clinic_id, account)
    where superseded_at is null and completed_at is null and wiped_at is null;
create index ix_clinic_access_command_clinic on clinic_access_command (clinic_id, account, issued_at desc);

-- What each Clinic Server reported. One row per (command, device); retries are idempotent.
create table clinic_access_result (
    command_id   uuid        not null references clinic_access_command (id),
    device_id    uuid        not null references device (id),
    branch_id    uuid        not null references branch (id),
    outcome      varchar(10) not null check (outcome in ('APPLIED', 'REJECTED')),
    code         varchar(64),
    login        varchar(64),
    processed_at timestamptz not null,
    received_at  timestamptz not null,
    primary key (command_id, device_id)
);
