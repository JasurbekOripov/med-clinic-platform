-- The doctor in charge of a stay, chosen by Reception at admission (owner, 2026-12-21). They earn their inpatient pay
-- rule on every paid bed-day of the stay. Stays admitted before have none.
alter table stay add column doctor_id uuid;

create index ix_stay_doctor on stay (doctor_id) where doctor_id is not null;
