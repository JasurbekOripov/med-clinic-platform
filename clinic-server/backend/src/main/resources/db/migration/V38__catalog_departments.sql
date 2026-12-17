-- Price list departments (owner, 2026-12-17): consultations, laboratory and the departments the Admin adds
-- (physiotherapy, ultrasound, ...) are kept apart. A group belongs to one: LAB and CONSULTATION are built in, any
-- other is a row of service_department. A group with no department is listed under "other services".
create table service_department (
    id          uuid         primary key,
    clinic_id   uuid         not null,
    branch_id   uuid         not null,
    name        varchar(100) not null,
    sort_order  int          not null default 0,
    created_at  timestamptz  not null,
    updated_at  timestamptz  not null,
    deleted_at  timestamptz,
    version     int          not null default 0
);

create unique index ux_service_department_name on service_department (branch_id, lower(name)) where deleted_at is null;

alter table service_group
    add column area          varchar(20) check (area in ('LAB', 'CONSULTATION', 'DEPARTMENT')),
    add column department_id uuid references service_department (id),
    add constraint service_group_department_check check (
        (area = 'DEPARTMENT' and department_id is not null) or (area is distinct from 'DEPARTMENT' and department_id is null)
    );

-- The groups the lab already prices its sections in are laboratory groups (a new column's starting value, as V35).
update service_group g set area = 'LAB'
where exists (select 1 from lab_section s where s.service_group_id = g.id and s.deleted_at is null);
