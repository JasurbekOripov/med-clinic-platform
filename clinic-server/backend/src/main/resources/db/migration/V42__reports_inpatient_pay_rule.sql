-- A doctor's pay for the bed-days of the stays they lead, separate from their consultations' rule (owner, 2026-12-21):
-- a percentage of each paid bed-day, or a fixed sum per paid bed-day.
create table inpatient_pay_rule (
    staff_id    uuid         primary key,
    clinic_id   uuid         not null,
    branch_id   uuid         not null,
    kind        varchar(8)   not null check (kind in ('PERCENT', 'FIXED')),
    value       bigint       not null check (value >= 0),
    updated_at  timestamptz  not null,
    version     int          not null default 0,
    check (kind <> 'PERCENT' or value <= 100)
);
