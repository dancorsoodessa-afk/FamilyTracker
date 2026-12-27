-- Client-facing roles must not hold table-level privileges that bypass RLS
-- or permit schema-level side effects. Application access remains through
-- row-scoped policies and the explicitly granted device RPC functions.
begin;

revoke truncate, trigger, references, maintain
  on all tables in schema public
  from anon, authenticated;

-- Keep the same least-privilege rule for tables created by future migrations.
alter default privileges for role postgres in schema public
  revoke truncate, trigger, references, maintain
  on tables from anon, authenticated;

commit;
