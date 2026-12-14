-- Split payment: one payment can be paid partly in cash, partly by card or transfer. Each part is a row; shift and
-- period totals add up the parts. payment.method stays for single-method payments and is 'MIXED' for split ones.
create table payment_part (
    payment_id  uuid         not null references payment (id),
    method      varchar(10)  not null check (method in ('CASH', 'CARD', 'TRANSFER')),
    amount      bigint       not null check (amount > 0),
    primary key (payment_id, method)
);

insert into payment_part (payment_id, method, amount)
select id, method, amount from payment where amount > 0;

do $$
declare r record;
begin
    for r in select conname, pg_get_constraintdef(oid) as def from pg_constraint
             where conrelid = 'payment'::regclass and contype = 'c'
    loop
        if r.def like '%''TRANSFER''%' then
            execute format('alter table payment drop constraint %I', r.conname);
        end if;
    end loop;
end $$;
alter table payment add constraint ck_payment_method check (method in ('CASH', 'CARD', 'TRANSFER', 'MIXED'));
