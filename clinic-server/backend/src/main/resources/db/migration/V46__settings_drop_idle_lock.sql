-- Owner (2026-12-24): the screen no longer locks after idle minutes; a person stays signed in until they sign out
-- (or the session's 12-hour idle / 14-hour absolute limit ends it). The idle-lock minutes setting goes away.
alter table clinic_settings drop column idle_lock_minutes;
