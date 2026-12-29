-- Track the last time each family member opened or refreshed the app.
alter table public.device_profiles
  add column if not exists last_seen_at timestamptz;

create or replace function private.device_list_members(p_profile_id uuid,p_device_key text)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid; v_result jsonb;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  update public.device_profiles
    set last_seen_at = now()
    where id = v_profile;

  select family_id into v_family
    from public.device_family_members
    where profile_id = v_profile
    order by joined_at
    limit 1;

  select coalesce(jsonb_agg(jsonb_build_object(
    'user_id', dp.id,
    'profile_id', dp.id,
    'display_name', dp.display_name,
    'role', dfm.role,
    'sharing_enabled', dfm.sharing_enabled,
    'last_seen_at', dp.last_seen_at
  ) order by dfm.joined_at), '[]'::jsonb)
  into v_result
  from public.device_family_members dfm
  join public.device_profiles dp on dp.id = dfm.profile_id
  where dfm.family_id = v_family;

  return v_result;
end;
$$;
