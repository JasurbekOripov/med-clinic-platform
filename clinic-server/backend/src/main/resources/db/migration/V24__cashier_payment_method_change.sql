-- The Admin corrects a payment's method (the cashier pressed "cash" for a card payment). The payment row carries the
-- current method, so shift and period totals follow; every change is kept here with its reason.
create table payment_correction (
    id          uuid         primary key,
    payment_id  uuid         not null references payment (id),
    old_method  varchar(10)  not null check (old_method in ('CASH', 'CARD', 'TRANSFER')),
    new_method  varchar(10)  not null check (new_method in ('CASH', 'CARD', 'TRANSFER')),
    reason      varchar(500) not null,
    by_id       uuid         not null,
    by_name     varchar(200) not null,
    created_at  timestamptz  not null,
    check (old_method <> new_method)
);

create index ix_payment_correction on payment_correction (payment_id, created_at);
