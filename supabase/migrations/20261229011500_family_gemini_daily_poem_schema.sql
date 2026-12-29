-- Reproducible schema for Gemini chat, daily poems and per-family Vault keys.
-- These objects are used only by authenticated Edge Functions through service_role.

create table if not exists public.family_api_usage (
  user_id uuid not null references auth.users(id) on delete cascade,
  action text not null check (action in ('gemini', 'translate', 'daily_poem', 'route')),
  window_start timestamptz not null,
  request_count integer not null default 0 check (request_count >= 0),
  updated_at timestamptz not null default now(),
  primary key (user_id, action, window_start)
);

create table if not exists public.family_daily_poem_cache (
  poem_number integer primary key check (poem_number between 1 and 178),
  persian_text text not null,
  russian_translation text not null,
  source_url text not null,
  updated_at timestamptz not null default now(),
  translations jsonb not null default '{}'::jsonb
);

alter table public.family_daily_poem_cache
  add column if not exists translations jsonb not null default '{}'::jsonb;

create table if not exists public.family_gemini_key_refs (
  family_id uuid primary key references public.families(id) on delete cascade,
  vault_secret_id uuid not null unique references vault.secrets(id) on delete cascade,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.family_api_usage enable row level security;
alter table public.family_daily_poem_cache enable row level security;
alter table public.family_gemini_key_refs enable row level security;

revoke all on table public.family_api_usage from public, anon, authenticated;
revoke all on table public.family_daily_poem_cache from public, anon, authenticated;
revoke all on table public.family_gemini_key_refs from public, anon, authenticated;
grant all on table public.family_api_usage to service_role;
grant all on table public.family_daily_poem_cache to service_role;
grant all on table public.family_gemini_key_refs to service_role;

create or replace function public.consume_family_api_quota(
  p_user_id uuid,
  p_action text,
  p_limit integer,
  p_window text default 'hour'
)
returns boolean
language plpgsql
security definer
set search_path to 'pg_catalog', 'public', 'auth'
as $function$
declare
  v_window_start timestamptz;
  v_count integer;
begin
  if p_user_id is null
     or p_action not in ('gemini', 'translate', 'daily_poem', 'route')
     or p_window not in ('hour', 'day')
     or p_limit < 1 or p_limit > 1000 then
    raise exception 'Invalid quota request';
  end if;

  v_window_start := date_trunc(p_window, now());
  insert into public.family_api_usage(user_id, action, window_start, request_count)
  values (p_user_id, p_action, v_window_start, 1)
  on conflict (user_id, action, window_start)
  do update set
    request_count = public.family_api_usage.request_count + 1,
    updated_at = now()
  returning request_count into v_count;

  return v_count <= p_limit;
end;
$function$;

create or replace function public.get_family_gemini_key(p_family_id uuid)
returns text
language sql
stable
security definer
set search_path to ''
as $function$
  select ds.decrypted_secret
  from public.family_gemini_key_refs r
  join vault.decrypted_secrets ds on ds.id = r.vault_secret_id
  where r.family_id = p_family_id
  limit 1;
$function$;

create or replace function public.upsert_family_gemini_key(p_family_id uuid, p_api_key text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  v_secret_id uuid;
  v_name text;
begin
  if p_family_id is null then
    raise exception 'Family id is required';
  end if;
  if length(btrim(coalesce(p_api_key, ''))) < 20 or length(btrim(p_api_key)) > 512 then
    raise exception 'Gemini API key length is invalid';
  end if;
  if not exists (select 1 from public.families f where f.id = p_family_id) then
    raise exception 'Family not found';
  end if;

  v_name := 'family-gemini-' || p_family_id::text;
  select r.vault_secret_id into v_secret_id
  from public.family_gemini_key_refs r
  where r.family_id = p_family_id
  for update;

  if v_secret_id is null then
    v_secret_id := vault.create_secret(btrim(p_api_key), v_name, 'Gemini API key for one FamilyTracker family');
    insert into public.family_gemini_key_refs(family_id, vault_secret_id)
    values (p_family_id, v_secret_id)
    on conflict (family_id) do update
      set vault_secret_id = excluded.vault_secret_id,
          updated_at = now();
  else
    perform vault.update_secret(
      v_secret_id,
      btrim(p_api_key),
      v_name,
      'Gemini API key for one FamilyTracker family'
    );
    update public.family_gemini_key_refs
    set updated_at = now()
    where family_id = p_family_id;
  end if;
end;
$function$;

revoke all on function public.consume_family_api_quota(uuid, text, integer, text) from public, anon, authenticated;
revoke all on function public.get_family_gemini_key(uuid) from public, anon, authenticated;
revoke all on function public.upsert_family_gemini_key(uuid, text) from public, anon, authenticated;
grant execute on function public.consume_family_api_quota(uuid, text, integer, text) to service_role;
grant execute on function public.get_family_gemini_key(uuid) to service_role;
grant execute on function public.upsert_family_gemini_key(uuid, text) to service_role;
