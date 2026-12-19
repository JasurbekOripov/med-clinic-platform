-- A ward's bed-day price is typed in the ward's settings (owner, 2026-12-19: "don't add services there"). The server keeps
-- each ward's bed-day service in a hidden price-list group (area INPATIENT) that the price list and Reception never show.
do $$
declare c text;
begin
    select con.conname into c
    from pg_constraint con
    join pg_attribute att on att.attrelid = con.conrelid and att.attnum = any (con.conkey)
    where con.conrelid = 'service_group'::regclass and con.contype = 'c' and att.attname = 'area'
      and pg_get_constraintdef(con.oid) not like '%department_id%';
    if c is not null then
        execute format('alter table service_group drop constraint %I', c);
    end if;
end $$;

alter table service_group
    add constraint service_group_area_check check (area in ('LAB', 'CONSULTATION', 'DEPARTMENT', 'INPATIENT'));

-- The service a stay bills its bed-days with, fixed at admission: a ward that later gets a service of its own (a new
-- price, a shared service split) never mixes up the days of patients already in it.
alter table stay add column service_id uuid;
update stay s set service_id = w.service_id from ward w where w.id = s.ward_id;
alter table stay alter column service_id set not null;
