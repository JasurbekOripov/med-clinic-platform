-- How a doctor is paid for their services: a percentage of what patients paid, or a fixed sum per paid service.
create table doctor_pay_rule (
    staff_id    uuid         primary key,
    clinic_id   uuid         not null,
    branch_id   uuid         not null,
    kind        varchar(8)   not null check (kind in ('PERCENT', 'FIXED')),
    value       bigint       not null check (value >= 0),
    updated_at  timestamptz  not null,
    version     int          not null default 0,
    check (kind <> 'PERCENT' or value <= 100)
);
