-- Inpatient wards and stays. A ward's bed-day price is a price-list service (Admin manages prices in one place);
-- a stay bills bed-days as ordinary services of its own visit, so payment, receipts and refunds work unchanged.
create table ward (
    id          uuid         primary key,
    clinic_id   uuid         not null,
    branch_id   uuid         not null,
    name        varchar(100) not null,
    beds        int          not null check (beds between 1 and 100),
    service_id  uuid         not null,
    active      boolean      not null default true,
    created_at  timestamptz  not null,
    updated_at  timestamptz  not null,
    deleted_at  timestamptz,
    version     int          not null default 0
);

create unique index ux_ward_name on ward (branch_id, lower(name)) where deleted_at is null;

create table stay (
    id             uuid         primary key,
    clinic_id      uuid         not null,
    branch_id      uuid         not null,
    patient_id     uuid         not null references patient (id),
    ward_id        uuid         not null references ward (id),
    bed_no         int          not null check (bed_no >= 1),
    visit_id       uuid         not null references visit (id),
    status         varchar(10)  not null check (status in ('ADMITTED', 'DISCHARGED')),
    admitted_at    timestamptz  not null,
    admitted_by    uuid,
    discharged_at  timestamptz,
    discharged_by  uuid,
    billed_days    int          not null check (billed_days >= 0),
    version        int          not null default 0,
    check ((status = 'DISCHARGED') = (discharged_at is not null))
);

-- One patient per bed and one current stay per patient.
create unique index ux_stay_bed on stay (ward_id, bed_no) where status = 'ADMITTED';
create unique index ux_stay_patient on stay (patient_id) where status = 'ADMITTED';
create index ix_stay_patient on stay (patient_id, admitted_at desc);

-- Doctor's written instructions and nurses' short notes under them.
create table stay_note (
    id           uuid          primary key,
    stay_id      uuid          not null references stay (id),
    kind         varchar(12)   not null check (kind in ('INSTRUCTION', 'NURSE_NOTE')),
    author_id    uuid          not null,
    author_name  varchar(200)  not null,
    text         varchar(4000) not null,
    created_at   timestamptz   not null
);

create index ix_stay_note on stay_note (stay_id, created_at);
