-- Floors of the inpatient department (owner, 2026-12-23: "they add a floor and then add rooms to it"); the board shows
-- each floor with its rooms in rows. Wards made before have no floor until the Admin picks one.
create table ward_floor (
    id          uuid         primary key,
    clinic_id   uuid         not null,
    branch_id   uuid         not null,
    name        varchar(50)  not null,
    sort_order  int          not null default 0,
    created_at  timestamptz  not null,
    updated_at  timestamptz  not null,
    deleted_at  timestamptz,
    version     int          not null default 0
);

create unique index ux_ward_floor_name on ward_floor (branch_id, lower(name)) where deleted_at is null;

alter table ward add column floor_id uuid references ward_floor (id);
create index ix_ward_floor on ward (floor_id) where deleted_at is null;
