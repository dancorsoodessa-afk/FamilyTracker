create table if not exists public.family_api_usage (
  user_id uuid not null references auth.users(id) on delete cascade,
  action text not null check (action in ('gemini', 'translate', 'daily_poem', 'route')),
  window_start timestamptz not null,
  request_count integer not null default 0 check (request_count >= 0),
  updated_at timestamptz not null default now(),
  primary key (user_id, action, window_start)
);

create index if not exists idx_family_api_usage_updated
  on public.family_api_usage(updated_at);

alter table public.family_api_usage enable row level security;
drop policy if exists deny_direct_access on public.family_api_usage;
create policy deny_direct_access on public.family_api_usage
  for all to anon, authenticated using (false) with check (false);
revoke all on public.family_api_usage from public, anon, authenticated;

create or replace function public.consume_family_api_quota(
  p_user_id uuid,
  p_action text,
  p_limit integer,
  p_window text default 'hour'
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, public, auth
as $$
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
$$;

revoke all on function public.consume_family_api_quota(uuid, text, integer, text)
  from public, anon, authenticated;
grant execute on function public.consume_family_api_quota(uuid, text, integer, text)
  to service_role;
