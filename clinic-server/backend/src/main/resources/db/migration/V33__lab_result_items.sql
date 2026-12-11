-- One form, many services (owner's decision, 2026-12): the clinic prices each test on its own (ALT, AST, glucose) but
-- fills them in on one shared form ("Biokimyo"). A service can fill only some rows of its form; null = every row.
alter table lab_template_service add column row_ids uuid[];

-- One result per form and visit: the paid services of a visit that use the same form become one job for the lab, one
-- page for the patient. Each service the result covers is a row here (visit item → result).
create table lab_result_item (
    visit_item_id  uuid         primary key references visit_item (id),
    result_id      uuid         not null references lab_result (id),
    service_name   varchar(200) not null,
    row_ids        uuid[],
    added_at       timestamptz  not null
);

create index ix_lab_result_item_result on lab_result_item (result_id, added_at);

-- Results so far each covered one service and the whole form.
insert into lab_result_item (visit_item_id, result_id, service_name, row_ids, added_at)
select visit_item_id, id, service_name, null, created_at from lab_result;

alter table lab_result drop column visit_item_id;
alter table lab_result drop column service_name;

create index ix_lab_result_open on lab_result (visit_id, template_id) where status <> 'READY';
