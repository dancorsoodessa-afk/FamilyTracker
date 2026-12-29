
alter table public.device_profiles
  add column if not exists avatar_key text not null default 'person';

create or replace function private.device_list_members(p_profile_id uuid, p_device_key text)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $function$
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

  select coalesce(jsonb_agg(jsonb_build_object(
    'user_id', dp.id,
    'profile_id', dp.id,
    'display_name', dp.display_name,
    'avatar_key', coalesce(dp.avatar_key, 'person'),
    'role', dfm.role,
    'sharing_enabled', dfm.sharing_enabled
  ) order by dfm.joined_at), '[]'::jsonb)
  into v_result
  from public.device_family_members dfm
  join public.device_profiles dp on dp.id = dfm.profile_id
  where dfm.family_id = v_family;
  return v_result;
end;
$function$;

create or replace function private.device_update_profile_avatar(
  p_profile_id uuid, p_device_key text, p_avatar_key text
)
returns text
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $function$
declare
  v_profile uuid;
  v_key text := lower(trim(coalesce(p_avatar_key, '')));
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if v_key not in ('person','woman','man','child','family','star','heart','sun') then
    raise exception 'Неизвестный вариант аватара';
  end if;
  update public.device_profiles
    set avatar_key = v_key
    where id = v_profile;
  return v_key;
end;
$function$;

create or replace function public.device_update_profile_avatar(
  p_profile_id uuid, p_device_key text, p_avatar_key text
)
returns text
language sql
set search_path = public, private, pg_temp
as $function$
  select private.device_update_profile_avatar(p_profile_id, p_device_key, p_avatar_key);
$function$;

revoke all on function private.device_update_profile_avatar(uuid, text, text) from public, anon;
grant execute on function private.device_update_profile_avatar(uuid, text, text) to authenticated, service_role;
revoke all on function public.device_update_profile_avatar(uuid, text, text) from public, anon;
grant execute on function public.device_update_profile_avatar(uuid, text, text) to authenticated, service_role;
