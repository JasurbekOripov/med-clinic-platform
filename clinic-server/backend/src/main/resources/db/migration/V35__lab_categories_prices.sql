-- Lab sections are the categories Reception sees (owner's decision, 2026-12-12): section "Bioximiya" is the price-list
-- group "Bioximiya", and the lab's tests are sold from it. Each section points at its group; the lab sets the prices.
alter table lab_section add column service_group_id uuid references service_group (id);

-- Existing sections: reuse a group with the same name (names are unique per branch), otherwise make one.
insert into service_group (id, clinic_id, branch_id, name, sort_order, created_at, updated_at, version)
select s.id, s.clinic_id, s.branch_id, s.name, 0, s.created_at, s.created_at, 0
from lab_section s
where s.deleted_at is null
  and not exists (
      select 1 from service_group g
      where g.branch_id = s.branch_id and lower(g.name) = lower(s.name) and g.deleted_at is null
  );

update lab_section s
set service_group_id = g.id
from service_group g
where s.deleted_at is null and g.deleted_at is null and g.branch_id = s.branch_id and lower(g.name) = lower(s.name);

-- New permission: the lab prices its own tests by default (roles are data, so existing Lab roles get it here).
update role set permissions = array_append(permissions, 'LAB_PRICES_MANAGE')
where template = 'LAB' and deleted_at is null and not ('LAB_PRICES_MANAGE' = any (permissions));

-- The lab prices a form itself: one service for the whole form (FORM) or one per priced row or heading (ROWS); null =
-- services linked by hand from the price list, as before. price_row is the row or heading a ROWS service is priced on.
alter table lab_template add column price_mode varchar(10);
alter table lab_template add constraint ck_lab_template_price_mode check (price_mode in ('FORM', 'ROWS'));
alter table lab_template_service add column price_row uuid;

-- Forms with several result columns (a smear from three points, titres 1:50 … 1:600): part of a version, like rows.
alter table lab_template_version add column columns jsonb not null default '[]'::jsonb;

-- The lab cancels an analysis or asks for a new sample, always with a reason (owner's decision, 2026-12-12).
alter table lab_result drop constraint lab_result_status_check;
alter table lab_result add constraint lab_result_status_check check (status in ('WAITING', 'DRAFT', 'READY', 'CANCELLED'));
alter table lab_result add column cancelled_at timestamptz;
alter table lab_result add column cancelled_by_name varchar(200);
alter table lab_result add column cancel_reason varchar(500);
alter table lab_result add column retake_at timestamptz;
alter table lab_result add column retake_reason varchar(500);
alter table lab_result add constraint ck_lab_result_cancelled check ((status = 'CANCELLED') = (cancelled_at is not null));

drop index ix_lab_result_work;
create index ix_lab_result_work on lab_result (created_at desc) where status in ('WAITING', 'DRAFT');
drop index ix_lab_result_to_collect;
create index ix_lab_result_to_collect on lab_result (created_at) where collected_at is null and status in ('WAITING', 'DRAFT');
