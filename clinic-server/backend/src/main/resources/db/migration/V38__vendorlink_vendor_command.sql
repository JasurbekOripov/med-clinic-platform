-- Signed commands from the Vendor Platform (owner's decision, 2026-12-15: the vendor sets the owner's and its own
-- superadmin's password). One row per command id: a resent command is never applied twice, an older one never undoes a
-- newer one, and the outcome is kept until a heartbeat delivered it. The password hash itself is never stored here.
create table vendor_command (
    id           uuid         primary key,
    type         varchar(60)  not null, -- 'UNVERIFIED' when the signature or payload could not be checked
    issued_at    timestamptz,           -- vendor's time, from the signed payload; null when unverified
    outcome      varchar(10)  not null check (outcome in ('APPLIED', 'REJECTED')),
    code         varchar(100),          -- why it was rejected
    login        varchar(50),           -- which account it was applied to
    processed_at timestamptz  not null,
    reported_at  timestamptz,           -- null until the vendor received the outcome
    check ((outcome = 'APPLIED') = (code is null))
);

create index ix_vendor_command_unreported on vendor_command (processed_at) where reported_at is null;
create index ix_vendor_command_applied on vendor_command (type, issued_at) where outcome = 'APPLIED';
