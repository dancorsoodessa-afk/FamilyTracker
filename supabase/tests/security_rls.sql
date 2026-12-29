-- Read-only security regression checks for FamilyTracker.
-- Run against a Supabase project with sufficient catalog visibility.
DO $$
BEGIN
  IF EXISTS (
    SELECT 1
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind = 'r'
      AND NOT c.relrowsecurity
  ) THEN
    RAISE EXCEPTION 'RLS regression: a public table has RLS disabled';
  END IF;

  IF EXISTS (
    SELECT 1
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind = 'r'
      AND c.relname LIKE 'device_%'
      AND has_table_privilege('anon', c.oid, 'SELECT')
  ) THEN
    RAISE EXCEPTION 'Access regression: anon can SELECT a device table';
  END IF;

  IF has_schema_privilege('anon', 'private', 'USAGE')
     OR has_schema_privilege('authenticated', 'private', 'USAGE') THEN
    RAISE EXCEPTION 'Access regression: private schema is exposed';
  END IF;

  IF has_schema_privilege('anon', 'public', 'CREATE')
     OR has_schema_privilege('authenticated', 'public', 'CREATE') THEN
    RAISE EXCEPTION 'Access regression: client role can CREATE in public schema';
  END IF;

  IF EXISTS (
    SELECT 1
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'public'
      AND p.prosecdef
      AND has_function_privilege('anon', p.oid, 'EXECUTE')
  ) THEN
    RAISE EXCEPTION 'Access regression: anon can execute a public SECURITY DEFINER function';
  END IF;
END;
$$;

SELECT
  'PASS' AS result,
  'RLS enabled on public tables; device tables protected from anon; private schema and public DDL protected; no anon execution of public SECURITY DEFINER functions' AS checks;
