-- Naznacheniya: the doctor's prescriptions as rows (medicine, dose, how often, days, note), printed as a table under
-- the conclusion. Stored with the conclusion and changed only by the same rules (author, same day).
alter table conclusion add column prescriptions jsonb not null default '[]'::jsonb;
-- The body may now be empty when the doctor writes only prescriptions.
create index ix_conclusion_author on conclusion (author_id, created_at desc);
