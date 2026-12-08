-- Simple stock of consumables (reagents, syringes, surgical materials): items with a unit and a minimum, and every
-- movement in, out or by count. Quantities are whole units of the item's unit (pieces, boxes, ml).
create table stock_item (
    id          uuid          primary key,
    clinic_id   uuid          not null,
    branch_id   uuid          not null,
    name        varchar(200)  not null,
    unit        varchar(20)   not null,
    min_qty     bigint        not null default 0 check (min_qty >= 0),
    balance     bigint        not null default 0 check (balance >= 0),
    active      boolean       not null default true,
    created_at  timestamptz   not null,
    updated_at  timestamptz   not null,
    deleted_at  timestamptz,
    version     int           not null default 0
);

create unique index ux_stock_item_name on stock_item (branch_id, lower(name)) where deleted_at is null;

create table stock_move (
    id             uuid          primary key,
    item_id        uuid          not null references stock_item (id),
    kind           varchar(6)    not null check (kind in ('IN', 'OUT', 'COUNT')),
    qty            bigint        not null,
    balance_after  bigint        not null check (balance_after >= 0),
    unit_price     bigint        check (unit_price >= 0),
    note           varchar(300)  not null,
    by_id          uuid          not null,
    by_name        varchar(200)  not null,
    created_at     timestamptz   not null,
    check ((kind = 'COUNT') or qty > 0)
);

create index ix_stock_move_item on stock_move (item_id, created_at desc);
create index ix_stock_move_created on stock_move (created_at desc);
