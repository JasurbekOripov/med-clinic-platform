-- Backups are encrypted to a public key; the matching private key is the owner's recovery key and is never stored.
alter table backup_settings add column public_key bytea check (public_key is null or length(public_key) = 32);
alter table backup_settings add column key_created_at timestamptz;

-- Optional second copy (USB / second disk / network share): null when no mirror is configured.
alter table backup_run add column mirror_status varchar(10) check (mirror_status in ('OK', 'FAILED'));
alter table backup_run add column mirror_error varchar(1000);
