-- The vendor sets a new password for a clinic server's Admin (the owner forgot it). Only the bcrypt hash is kept,
-- and only until that server answers; the server picks it up with its next heartbeat (clinics only call out).
create table admin_password_reset (
    id            uuid         primary key,
    clinic_id     uuid         not null references clinic (id),
    branch_id     uuid         not null references branch (id),
    login         varchar(64)  not null,
    password_hash varchar(100),
    created_by    uuid         not null,
    created_at    timestamptz  not null,
    delivered_at  timestamptz,
    outcome       varchar(20)  check (outcome in ('APPLIED', 'UNKNOWN_LOGIN', 'NOT_ADMIN', 'INVALID')),
    finished_at   timestamptz,
    cancelled_at  timestamptz,
    check ((finished_at is null) = (outcome is null)),
    check (password_hash is not null or finished_at is not null or cancelled_at is not null)
);

-- At most one waiting per branch: a newer one replaces it.
create unique index ux_admin_password_reset_open on admin_password_reset (branch_id)
    where finished_at is null and cancelled_at is null;
create index ix_admin_password_reset_branch on admin_password_reset (branch_id, created_at desc);
