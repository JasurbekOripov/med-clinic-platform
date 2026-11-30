-- Report fields copied onto each payment line at payment time (who performed it, which service and group), so money
-- reports read only the cashier's own records. Existing lines are filled from the visit they paid for.
alter table payment_line add column service_id uuid;
alter table payment_line add column group_name varchar(100);
alter table payment_line add column doctor_id uuid;

update payment_line pl
set service_id = vi.service_id, group_name = vi.group_name, doctor_id = vi.doctor_id
from visit_item vi
where vi.id = pl.visit_item_id;

create index ix_payment_line_doctor on payment_line (doctor_id) where doctor_id is not null;
