-- Queue numbers are given when Reception orders the services (printed on the registration check), not at payment.
-- A ticket waits as PENDING (not on the queue screen) until one of its services is paid or allowed by the Admin.
alter table ticket alter column payment_id drop not null;
alter table ticket drop constraint ticket_status_check;
alter table ticket add constraint ticket_status_check check (status in ('PENDING', 'WAITING', 'DONE', 'CANCELLED'));

-- Only paid (or allowed) services are listed on the queue screen.
alter table ticket_item add column paid boolean not null default true;

create index ix_ticket_visit on ticket (visit_id);
