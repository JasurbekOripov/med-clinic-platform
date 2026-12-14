-- Staff salary: a fixed monthly amount (the default); a share of services comes from doctor_pay_rule.
create table staff_salary (
    staff_id    uuid         primary key,
    clinic_id   uuid         not null,
    branch_id   uuid         not null,
    monthly     bigint       not null check (monthly >= 0),
    updated_at  timestamptz  not null,
    version     int          not null default 0
);

-- Bonuses, advances and fines of one month (whole UZS); soft-deleted when entered by mistake.
create table salary_adjustment (
    id               uuid          primary key,
    clinic_id        uuid          not null,
    branch_id        uuid          not null,
    staff_id         uuid          not null,
    month            date          not null check (extract(day from month) = 1),
    kind             varchar(10)   not null check (kind in ('BONUS', 'ADVANCE', 'FINE')),
    amount           bigint        not null check (amount > 0),
    note             varchar(300)  not null,
    created_by       uuid          not null,
    created_by_name  varchar(200)  not null,
    created_at       timestamptz   not null,
    deleted_at       timestamptz
);

create index ix_salary_adjustment_month on salary_adjustment (month, staff_id) where deleted_at is null;
