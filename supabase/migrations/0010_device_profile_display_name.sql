-- Allow a device owner to correct the name shown to the whole family.
create or replace function private.device_update_profile_name(
  p_profile_id uuid,
  p_device_key text,
  p_display_name text
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_name text := trim(coalesce(p_display_name, ''));
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if char_length(v_name) < 1 or char_length(v_name) > 80 then
    raise exception 'Имя должно содержать от 1 до 80 символов';
  end if;

  update public.device_profiles
  set display_name = v_name, updated_at = now()
  where id = v_profile and auth_user_id = auth.uid();

  if not found then
    raise exception 'Профиль этого телефона не найден';
  end if;
  return true;
end;
$$;

create or replace function public.device_update_profile_name(
  p_profile_id uuid,
  p_device_key text,
  p_display_name text
)
returns boolean
language sql
security invoker
set search_path = public, private, pg_temp
as $body$
  select private.device_update_profile_name(p_profile_id, p_device_key, p_display_name);
$body$;

revoke all on function private.device_update_profile_name(uuid, text, text) from public, anon;
grant execute on function private.device_update_profile_name(uuid, text, text) to authenticated;
revoke all on function public.device_update_profile_name(uuid, text, text) from public, anon;
grant execute on function public.device_update_profile_name(uuid, text, text) to authenticated;
