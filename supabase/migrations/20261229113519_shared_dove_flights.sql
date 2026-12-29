-- Shared map-flight events: every family device can render the same dove flight.
create table if not exists public.device_dove_flights (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null,
  conversation_id uuid not null,
  sender_profile_id uuid not null,
  recipient_profile_id uuid not null,
  from_latitude double precision not null,
  from_longitude double precision not null,
  to_latitude double precision not null,
  to_longitude double precision not null,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default (now() + interval '30 seconds'),
  constraint device_dove_flights_valid_coords check (
    from_latitude between -90 and 90 and from_longitude between -180 and 180
    and to_latitude between -90 and 90 and to_longitude between -180 and 180
  ),
  constraint device_dove_flights_distinct_profiles check (sender_profile_id <> recipient_profile_id)
);

create index if not exists idx_device_dove_flights_family_recent
  on public.device_dove_flights(family_id, created_at desc);
alter table public.device_dove_flights enable row level security;
drop policy if exists deny_direct_access on public.device_dove_flights;
create policy deny_direct_access on public.device_dove_flights
  for all to anon, authenticated using (false) with check (false);

create or replace function private.device_add_dove_flight(
  p_profile_id uuid,
  p_device_key text,
  p_conversation_id uuid,
  p_recipient_profile_id uuid,
  p_from_latitude double precision,
  p_from_longitude double precision,
  p_to_latitude double precision,
  p_to_longitude double precision
) returns uuid
language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_family uuid;
  v_id uuid;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if p_recipient_profile_id is null or p_recipient_profile_id = v_profile then
    raise exception 'Некорректный получатель полёта';
  end if;
  if p_from_latitude is null or p_from_longitude is null or p_to_latitude is null or p_to_longitude is null
    or p_from_latitude not between -90 and 90 or p_from_longitude not between -180 and 180
    or p_to_latitude not between -90 and 90 or p_to_longitude not between -180 and 180 then
    raise exception 'Некорректные координаты полёта';
  end if;
  if not exists (
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = v_profile
  ) or not exists (
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = p_recipient_profile_id
  ) then
    raise exception 'Нет доступа к этому чату или получателю';
  end if;
  select family_id into v_family
    from public.device_family_members
    where profile_id = v_profile
    order by joined_at limit 1;
  if v_family is null then raise exception 'Семья не подключена'; end if;

  delete from public.device_dove_flights where created_at < now() - interval '2 days';
  insert into public.device_dove_flights(
    family_id, conversation_id, sender_profile_id, recipient_profile_id,
    from_latitude, from_longitude, to_latitude, to_longitude
  ) values (
    v_family, p_conversation_id, v_profile, p_recipient_profile_id,
    p_from_latitude, p_from_longitude, p_to_latitude, p_to_longitude
  ) returning id into v_id;
  return v_id;
end;
$$;

create or replace function private.device_list_dove_flights(
  p_profile_id uuid,
  p_device_key text
) returns jsonb
language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_family uuid;
  v_result jsonb;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  select family_id into v_family
    from public.device_family_members
    where profile_id = v_profile
    order by joined_at limit 1;
  if v_family is null then return '[]'::jsonb; end if;

  select coalesce(jsonb_agg(jsonb_build_object(
    'id', f.id,
    'from_latitude', f.from_latitude,
    'from_longitude', f.from_longitude,
    'to_latitude', f.to_latitude,
    'to_longitude', f.to_longitude,
    'created_at', f.created_at
  ) order by f.created_at, f.id), '[]'::jsonb)
  into v_result
  from public.device_dove_flights f
  where f.family_id = v_family
    and f.created_at >= now() - interval '30 seconds'
    and f.expires_at > now();
  return v_result;
end;
$$;

revoke all on function private.device_add_dove_flight(uuid,text,uuid,uuid,double precision,double precision,double precision,double precision) from public, anon;
revoke all on function private.device_list_dove_flights(uuid,text) from public, anon;
grant execute on function private.device_add_dove_flight(uuid,text,uuid,uuid,double precision,double precision,double precision,double precision) to authenticated;
grant execute on function private.device_list_dove_flights(uuid,text) to authenticated;

create or replace function public.device_add_dove_flight(
  p_profile_id uuid, p_device_key text, p_conversation_id uuid, p_recipient_profile_id uuid,
  p_from_latitude double precision, p_from_longitude double precision,
  p_to_latitude double precision, p_to_longitude double precision
) returns uuid language sql security invoker set search_path = public, private, pg_temp
as $$
  select private.device_add_dove_flight(
    p_profile_id, p_device_key, p_conversation_id, p_recipient_profile_id,
    p_from_latitude, p_from_longitude, p_to_latitude, p_to_longitude
  );
$$;

create or replace function public.device_list_dove_flights(p_profile_id uuid, p_device_key text)
returns jsonb language sql security invoker set search_path = public, private, pg_temp
as $$ select private.device_list_dove_flights(p_profile_id, p_device_key); $$;

revoke all on function public.device_add_dove_flight(uuid,text,uuid,uuid,double precision,double precision,double precision,double precision) from public, anon;
revoke all on function public.device_list_dove_flights(uuid,text) from public, anon;
grant execute on function public.device_add_dove_flight(uuid,text,uuid,uuid,double precision,double precision,double precision,double precision) to authenticated;
grant execute on function public.device_list_dove_flights(uuid,text) to authenticated;
