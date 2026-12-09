-- Staff who resign are deactivated, never deleted: their name stays on visits, conclusions, payments, audit and
-- salary history. Guard it in the database so no code path or manual SQL can remove the rows.
-- (TRUNCATE, used only by tests to reset the database, does not fire row triggers.)
create function forbid_delete() returns trigger language plpgsql as $$
begin
    raise exception 'rows of % are never deleted; deactivate instead', tg_table_name
        using errcode = 'restrict_violation';
end;
$$;

create trigger trg_staff_no_delete before delete on staff for each row execute function forbid_delete();
create trigger trg_staff_employment_no_delete before delete on staff_employment for each row execute function forbid_delete();
