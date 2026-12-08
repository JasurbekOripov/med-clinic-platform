-- Telegram report bot: the Admin stores the bot token (encrypted with the local secret key), staff allowed to see
-- reports link their Telegram chat with a one-time code, and the server sends a daily summary of totals only (no
-- patient data ever leaves the clinic server this way).
create table telegram_settings (
    id               int           primary key check (id = 1),
    token            bytea,
    bot_username     varchar(100),
    enabled          boolean       not null default true,
    daily_time       time          not null default '21:00',
    last_update_id   bigint        not null default 0,
    last_daily_date  date,
    last_ok_at       timestamptz,
    last_error       varchar(60),
    updated_at       timestamptz   not null
);

create table telegram_recipient (
    id          uuid          primary key,
    staff_id    uuid          not null,
    staff_name  varchar(200)  not null,
    chat_id     bigint        not null unique,
    language    varchar(8)    not null,
    linked_at   timestamptz   not null
);

create index ix_telegram_recipient_staff on telegram_recipient (staff_id);

create table telegram_link_code (
    code        varchar(12)   primary key,
    staff_id    uuid          not null,
    staff_name  varchar(200)  not null,
    language    varchar(8)    not null,
    expires_at  timestamptz   not null
);
