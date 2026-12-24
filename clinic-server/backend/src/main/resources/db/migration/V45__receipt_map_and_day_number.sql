-- Owner (2026-12-24): the reception check gets longer and more useful.
-- 1. A link to the clinic's place on a map (set by the Admin), printed on the check as a QR code.
alter table clinic_settings add column map_url varchar(500);

-- 2. Every visit gets its number of the day: 1, 2, 3 ... from midnight, Tashkent time (UTC+5, no daylight saving).
--    A counter row per branch and day hands out the numbers, so two receptionists saving at once never get the same one.
create table visit_day_counter (
    branch_id  uuid     not null,
    day        date     not null,
    last_no    integer  not null,
    primary key (branch_id, day)
);

alter table visit add column day_no integer;

update visit v set day_no = n.rn
from (
    select id, row_number() over (partition by branch_id, ((created_at at time zone 'UTC') + interval '5 hours')::date order by visit_no) as rn
    from visit
) n
where n.id = v.id;

insert into visit_day_counter (branch_id, day, last_no)
select branch_id, ((created_at at time zone 'UTC') + interval '5 hours')::date, max(day_no)
from visit
group by 1, 2;
