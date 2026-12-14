-- Operations (surgery): operating rooms set up by the Admin, and the operation journal. An operation is planned for a
-- patient in a room at a time, then either done (the surgeon writes the protocol) or cancelled with a reason. Payment
-- stays as for any service: Reception orders the operation's price-list service and the cashier takes the money.
create table operating_room (
    id          uuid          primary key,
    clinic_id   uuid          not null,
    branch_id   uuid          not null,
    name        varchar(100)  not null,
    active      boolean       not null default true,
    created_at  timestamptz   not null,
    updated_at  timestamptz   not null,
    deleted_at  timestamptz,
    version     int           not null default 0
);

create unique index ux_operating_room_name on operating_room (branch_id, lower(name)) where deleted_at is null;

create table operation (
    id                     uuid          primary key,
    clinic_id              uuid          not null,
    branch_id              uuid          not null,
    patient_id             uuid          not null references patient (id),
    room_id                uuid          references operating_room (id),
    planned_at             timestamptz   not null,
    duration_min           int           not null check (duration_min between 5 and 1440),
    procedure_name         varchar(300)  not null,
    surgeon_id             uuid          not null,
    surgeon_name           varchar(200)  not null,
    assistants             varchar(500),
    anesthesiologist_id    uuid,
    anesthesiologist_name  varchar(200),
    anesthesia             varchar(10)   not null check (anesthesia in ('GENERAL', 'SPINAL', 'EPIDURAL', 'LOCAL', 'SEDATION', 'NONE')),
    note                   varchar(2000),
    status                 varchar(10)   not null check (status in ('PLANNED', 'DONE', 'CANCELLED')),
    started_at             timestamptz,
    ended_at               timestamptz,
    protocol               text,
    done_at                timestamptz,
    done_by                uuid,
    cancel_reason          varchar(500),
    created_by             uuid,
    created_at             timestamptz   not null,
    updated_at             timestamptz   not null,
    version                int           not null default 0,
    check ((status = 'DONE') = (protocol is not null and started_at is not null and ended_at is not null)),
    check ((status = 'CANCELLED') = (cancel_reason is not null)),
    check (ended_at is null or started_at is null or ended_at >= started_at)
);

create index ix_operation_planned on operation (planned_at);
create index ix_operation_patient on operation (patient_id, planned_at desc);
create index ix_operation_room on operation (room_id, planned_at) where status = 'PLANNED';
