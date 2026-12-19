-- Doctors the Admin ticked for a per-doctor service (owner, 2026-12-19): Reception can choose only them. Before,
-- every active member of staff allowed to write consultations could be chosen, support staff included.
-- Existing consultations start with nobody ticked (owner's choice); own prices already saved stay in
-- service_doctor_price and apply again when that doctor is ticked.
-- Part of the service aggregate: replaced together with it (the service's version guards concurrent edits).
create table service_doctor (
    service_id  uuid  not null references service_item (id),
    staff_id    uuid  not null,
    primary key (service_id, staff_id)
);
