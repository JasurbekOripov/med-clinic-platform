-- Lab sections ("bo'lim": IXLA, IFA, biochemistry, ...), created by the lab. A form belongs to at most one section;
-- the worklist can be filtered by section and the section is printed on the result.
create table lab_section (
    id          uuid         primary key,
    clinic_id   uuid         not null,
    branch_id   uuid         not null,
    name        varchar(60)  not null,
    active      boolean      not null default true,
    created_at  timestamptz  not null,
    updated_at  timestamptz  not null,
    deleted_at  timestamptz,
    version     int          not null default 0
);

create unique index ux_lab_section_name on lab_section (branch_id, lower(name)) where deleted_at is null;

alter table lab_template add column section_id uuid references lab_section (id);
create index ix_lab_template_section on lab_template (section_id) where deleted_at is null;
