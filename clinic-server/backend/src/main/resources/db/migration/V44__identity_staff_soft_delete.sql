-- Owner's decision (2026-12): the Admin may delete a staff account. It is a soft delete: the row and the work history
-- stay (names on old visits, salary periods), the account is hidden from the staff list and cannot sign in, and its
-- login may be given to someone new. Logins stay unique among accounts that are not deleted.
alter table staff add column deleted_at timestamptz;

drop index ux_staff_login;
create unique index ux_staff_login on staff (lower(login)) where deleted_at is null;
