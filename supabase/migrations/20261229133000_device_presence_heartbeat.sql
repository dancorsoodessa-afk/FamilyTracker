-- Add an explicit heartbeat so online status is not tied to GPS movement.
alter table public.device_profiles
  add column if not exists last_seen_at timestamptz;

create or replace function private.device_touch_presence(
  p_profile_id uuid,
  p_device_key text
) returns boolean
language plpgsql
security definer
set search_path=''
as $$
declare
  v_profile uuid;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  update public.device_profiles
     set last_seen_at = now()
   where id = v_profile;
  return found;
end;
$$;

revoke all on function private.device_touch_presence(uuid,text) from public,anon;
grant execute on function private.device_touch_presence(uuid,text) to authenticated;

create or replace function public.device_touch_presence(
  p_profile_id uuid,
  p_device_key text
) returns boolean
language sql
security invoker
set search_path=''
as $$
  select private.device_touch_presence(p_profile_id,p_device_key);
$$;

revoke all on function public.device_touch_presence(uuid,text) from public,anon;
grant execute on function public.device_touch_presence(uuid,text) to authenticated;

create or replace function private.device_list_locations(
  p_profile_id uuid,
  p_device_key text
) returns jsonb
language plpgsql
security definer
set search_path=''
as $$
declare
  v_profile uuid;
  v_family uuid;
  v_result jsonb;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family
    from public.device_family_members
   where profile_id=v_profile
   order by joined_at
   limit 1;

  select coalesce(jsonb_agg(jsonb_build_object(
    'user_id',dp.id,
    'profile_id',dp.id,
    'display_name',dp.display_name,
    'latitude',l.latitude,
    'longitude',l.longitude,
    'accuracy_m',l.accuracy_m,
    'battery_percent',l.battery_percent,
    'recorded_at',l.recorded_at,
    'last_seen_at',dp.last_seen_at
  ) order by l.recorded_at desc),'[]'::jsonb)
    into v_result
  from public.device_location_updates l
  join public.device_family_members dfm
    on dfm.family_id=l.family_id and dfm.profile_id=l.profile_id
  join public.device_profiles dp on dp.id=l.profile_id
  where l.family_id=v_family and dfm.sharing_enabled;

  return v_result;
end;
$$;

revoke all on function private.device_list_locations(uuid,text) from public,anon;
grant execute on function private.device_list_locations(uuid,text) to authenticated;
