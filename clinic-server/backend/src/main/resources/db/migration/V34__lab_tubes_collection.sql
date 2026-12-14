-- Tubes and sample collection (owner's decision, 2026-12): the patient gives blood once. The lab names its own tube
-- types (cap colour is only a visual aid; the program ships no medical defaults) and sets one per form; after payment
-- the tests of a visit are grouped by tube, so the nurse sees "2 tubes" and marks them collected.
create table lab_tube_type (
    id          uuid         primary key,
    clinic_id   uuid         not null,
    branch_id   uuid         not null,
    name        varchar(60)  not null,
    color       varchar(20)  not null,
    active      boolean      not null default true,
    created_at  timestamptz  not null,
    updated_at  timestamptz  not null,
    deleted_at  timestamptz,
    version     int          not null default 0
);

create unique index ux_lab_tube_type_name on lab_tube_type (branch_id, lower(name)) where deleted_at is null;

alter table lab_template add column tube_type_id uuid references lab_tube_type (id);

alter table lab_result add column collected_at timestamptz;
alter table lab_result add column collected_by uuid;
alter table lab_result add column collected_by_name varchar(200);

-- Results the lab already worked on had their sample, whenever it was taken.
update lab_result set collected_at = created_at where status <> 'WAITING';

create index ix_lab_result_to_collect on lab_result (created_at) where collected_at is null and status <> 'READY';

-- New permission: the lab and nurses collect samples by default (roles are data, so existing roles get it here).
update role set permissions = array_append(permissions, 'SAMPLE_COLLECT')
where template in ('LAB', 'NURSE') and deleted_at is null and not ('SAMPLE_COLLECT' = any (permissions));
