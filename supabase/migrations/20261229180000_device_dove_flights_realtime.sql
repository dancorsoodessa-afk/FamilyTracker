-- Secure family-only read access for Realtime delivery of dedicated dove-flight events.
-- The app writes flights through SECURITY DEFINER RPCs; clients can only read rows
-- belonging to a family that contains one of their authenticated device profiles.
create or replace function private.can_receive_family_dove_flight(p_family_id uuid)
returns boolean
language sql
stable
security definer
set search_path = pg_catalog, public, auth, private
as $$
  select exists (
    select 1
    from public.device_family_members dfm
    join public.device_profiles dp on dp.id = dfm.profile_id
    where dfm.family_id = p_family_id
      and dp.auth_user_id = auth.uid()
  );
$$;

revoke all on function private.can_receive_family_dove_flight(uuid) from public, anon;
grant execute on function private.can_receive_family_dove_flight(uuid) to authenticated;

grant select on public.device_dove_flights to authenticated;
-- Preserve the existing no-direct-write boundary while allowing only family-scoped reads.
drop policy if exists deny_direct_access on public.device_dove_flights;
create policy deny_direct_insert on public.device_dove_flights
  for insert to anon, authenticated with check (false);
create policy deny_direct_update on public.device_dove_flights
  for update to anon, authenticated using (false) with check (false);
create policy deny_direct_delete on public.device_dove_flights
  for delete to anon, authenticated using (false);
drop policy if exists family_dove_flights_realtime_select on public.device_dove_flights;
create policy family_dove_flights_realtime_select
  on public.device_dove_flights
  for select
  to authenticated
  using (private.can_receive_family_dove_flight(family_id));

do $$
begin
  if not exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime'
      and schemaname = 'public'
      and tablename = 'device_dove_flights'
  ) then
    alter publication supabase_realtime add table public.device_dove_flights;
  end if;
end
$$;

-- Return the participant IDs as well as coordinates so a device can replay the
-- latest family flight when its map was closed during the original broadcast.
create or replace function private.device_list_dove_flights(p_profile_id uuid, p_device_key text)
returns jsonb
language plpgsql
security definer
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
    order by joined_at
    limit 1;
  if v_family is null then return '[]'::jsonb; end if;

  select coalesce(jsonb_agg(jsonb_build_object(
    'id', f.id,
    'sender_profile_id', f.sender_profile_id,
    'recipient_profile_id', f.recipient_profile_id,
    'from_latitude', f.from_latitude,
    'from_longitude', f.from_longitude,
    'to_latitude', f.to_latitude,
    'to_longitude', f.to_longitude,
    'created_at', f.created_at
  ) order by f.created_at, f.id), '[]'::jsonb)
  into v_result
  from public.device_dove_flights f
  where f.family_id = v_family
    and f.created_at >= now() - interval '24 hours';
  return v_result;
end;
$$;
