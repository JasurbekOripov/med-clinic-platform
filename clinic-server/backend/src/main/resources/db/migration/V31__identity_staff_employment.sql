-- When each person worked here: from registration (or re-activation) to deactivation. Salary pays the days inside
-- these periods. Kept by a trigger so every way of creating, deactivating or re-activating staff is covered.
create table staff_employment (
    staff_id  uuid         not null references staff (id),
    from_at   timestamptz  not null,
    to_at     timestamptz,
    primary key (staff_id, from_at),
    check (to_at is null or to_at >= from_at)
);

create unique index ux_staff_employment_open on staff_employment (staff_id) where to_at is null;

insert into staff_employment (staff_id, from_at, to_at)
select id, created_at, case when active then null else greatest(updated_at, created_at) end from staff;

create function staff_employment_track() returns trigger language plpgsql as $$
begin
    if tg_op = 'INSERT' then
        if new.active then
            insert into staff_employment (staff_id, from_at) values (new.id, new.created_at);
        end if;
    elsif new.active and not old.active then
        insert into staff_employment (staff_id, from_at) values (new.id, new.updated_at) on conflict do nothing;
    elsif old.active and not new.active then
        update staff_employment set to_at = greatest(new.updated_at, from_at) where staff_id = new.id and to_at is null;
    end if;
    return new;
end;
$$;

create trigger trg_staff_employment after insert or update of active on staff
    for each row execute function staff_employment_track();
