-- Shared family credentials must not grant owner privileges to every device.
-- The device that creates the family is assigned owner by device_create_family.
-- Any later device joining through the same account is a member by default.
create or replace function private.register_device_profile(
  p_display_name text,
  p_device_key text
)
returns uuid
language plpgsql
security definer
set search_path to 'pg_catalog', 'public', 'auth', 'private'
as $function$
declare
  v_user uuid := auth.uid();
  v_profile uuid;
  v_name text := trim(coalesce(p_display_name, ''));
  v_hash text;
begin
  if v_user is null then
    raise exception 'Требуется вход';
  end if;
  if char_length(v_name) < 1 or char_length(v_name) > 80 then
    raise exception 'Введите имя от 1 до 80 символов';
  end if;
  if p_device_key is null or char_length(p_device_key) < 32 or char_length(p_device_key) > 200 then
    raise exception 'Недействительный ключ устройства';
  end if;

  v_hash := encode(extensions.digest(p_device_key, 'sha256'), 'hex');

  insert into public.device_profiles(auth_user_id, device_key_hash, display_name)
  values (v_user, v_hash, v_name)
  on conflict (auth_user_id, device_key_hash)
  do update set display_name = excluded.display_name, updated_at = now()
  returning id into v_profile;

  -- A newly registered device never inherits the account-level owner role.
  -- Existing device roles are preserved by ON CONFLICT DO NOTHING.
  insert into public.device_family_members(family_id, profile_id, role, sharing_enabled)
  select fm.family_id, v_profile, 'member', false
  from public.family_members fm
  where fm.user_id = v_user
  on conflict (family_id, profile_id) do nothing;

  insert into public.device_conversation_members(conversation_id, profile_id)
  select c.id, v_profile
  from public.conversations c
  join public.family_members fm on fm.family_id = c.family_id
  where fm.user_id = v_user
    and c.kind = 'family'
  on conflict (conversation_id, profile_id) do nothing;

  return v_profile;
end;
$function$;

create or replace function public.register_device_profile(
  p_display_name text,
  p_device_key text
)
returns uuid
language sql
security invoker
set search_path to public, private, pg_temp
as $body$
  select private.register_device_profile(p_display_name, p_device_key);
$body$;

revoke all on function private.register_device_profile(text, text) from public, anon;
grant execute on function private.register_device_profile(text, text) to authenticated;
revoke all on function public.register_device_profile(text, text) from public, anon;
grant execute on function public.register_device_profile(text, text) to authenticated;

-- The legacy account-level invite function checks family_members.role='owner'.
-- With shared credentials that would let every device act as the owner.
-- The app uses device_create_family_invite, which checks the device profile role.
revoke all on function private.create_family_invite() from public, anon, authenticated;
revoke all on function public.create_family_invite() from public, anon, authenticated;
