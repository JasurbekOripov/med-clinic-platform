-- Tube labels (owner's request, 2026-12-13): a barcode number per visit, lab section and tube type, printed at sample
-- collection. Shared by the results in that tube and section; a retake clears it, so the new tube gets a new number.
create sequence lab_sample_seq start with 100001;

alter table lab_result add column sample_no bigint;

create index ix_lab_result_sample_no on lab_result (sample_no) where sample_no is not null;
