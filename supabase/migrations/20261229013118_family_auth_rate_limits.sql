-- Server-side throttling for the public shared-family login endpoint.
-- This migration is intentionally staged in Git only until migration history is reconciled.
create table if not exists public.family_auth_rate_limits (
    bucket_key text primary key,
    action text not null check (action in ('register', 'login', 'migrate')),
    window_started_at timestamptz not null,
    request_count integer not null check (request_count > 0),
    updated_at timestamptz not null default now()
);

create index if not exists family_auth_rate_limits_updated_at_idx
    on public.family_auth_rate_limits(updated_at);

alter table public.family_auth_rate_limits enable row level security;
revoke all on table public.family_auth_rate_limits from public, anon, authenticated, service_role;

create or replace function public.consume_family_auth_rate_limit(
    p_bucket_key text,
    p_action text,
    p_limit integer,
    p_window_seconds integer
) returns boolean
language plpgsql
security definer
set search_path = pg_catalog, public
as $function$
declare
    v_count integer;
    v_window_started_at timestamptz;
begin
    if p_bucket_key is null or length(p_bucket_key) <> 64
       or p_bucket_key !~ '^[0-9a-f]{64}$'
       or p_action not in ('register', 'login', 'migrate')
       or p_limit < 1 or p_limit > 100
       or p_window_seconds < 30 or p_window_seconds > 86400 then
        raise exception 'Invalid family auth rate-limit request';
    end if;

    delete from public.family_auth_rate_limits where updated_at < now() - interval '2 days';

    insert into public.family_auth_rate_limits(
        bucket_key, action, window_started_at, request_count, updated_at
    )
    values (p_bucket_key, p_action, now(), 1, now())
    on conflict (bucket_key) do update
    set action = excluded.action,
        window_started_at = case
            when public.family_auth_rate_limits.window_started_at
                 <= now() - make_interval(secs => p_window_seconds)
            then now()
            else public.family_auth_rate_limits.window_started_at
        end,
        request_count = case
            when public.family_auth_rate_limits.window_started_at
                 <= now() - make_interval(secs => p_window_seconds)
            then 1
            else public.family_auth_rate_limits.request_count + 1
        end,
        updated_at = now()
    returning request_count, window_started_at
    into v_count, v_window_started_at;

    return v_count <= p_limit;
end;
$function$;

revoke all on function public.consume_family_auth_rate_limit(text, text, integer, integer)
    from public, anon, authenticated;
grant execute on function public.consume_family_auth_rate_limit(text, text, integer, integer)
    to service_role;
