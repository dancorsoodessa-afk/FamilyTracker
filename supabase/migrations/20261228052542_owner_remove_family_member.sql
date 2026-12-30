
create or replace function private.device_remove_family_member(
  p_profile_id uuid,
  p_device_key text,
  p_target_profile_id uuid
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $function$
declare
  v_profile uuid;
  v_family uuid;
  v_role text;
  v_target_role text;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  select family_id, role into v_family, v_role
    from public.device_family_members
    where profile_id = v_profile
    limit 1;
  if v_family is null then raise exception 'Сначала подключите семью'; end if;
  if v_role <> 'owner' then raise exception 'Удалять участников может только владелец семьи'; end if;
  if p_target_profile_id is null or p_target_profile_id = v_profile then
    raise exception 'Нельзя удалить собственный профиль';
  end if;

  select role into v_target_role
    from public.device_family_members
    where family_id = v_family and profile_id = p_target_profile_id;
  if v_target_role is null then raise exception 'Участник не найден в этой семье'; end if;
  if v_target_role = 'owner' then raise exception 'Нельзя удалить владельца семьи'; end if;

  -- Revoke access to all family and direct conversations before removing membership.
  delete from public.device_conversation_members
    where profile_id = p_target_profile_id;

  delete from public.device_family_members
    where family_id = v_family and profile_id = p_target_profile_id;

  return true;
end;
$function$;

create or replace function public.device_remove_family_member(
  p_profile_id uuid,
  p_device_key text,
  p_target_profile_id uuid
)
returns boolean
language sql
set search_path = public, private, pg_temp
as $function$
  select private.device_remove_family_member(
    p_profile_id, p_device_key, p_target_profile_id
  );
$function$;

revoke all on function private.device_remove_family_member(uuid, text, uuid) from public, anon;
grant execute on function private.device_remove_family_member(uuid, text, uuid) to authenticated, service_role;
revoke all on function public.device_remove_family_member(uuid, text, uuid) from public, anon;
grant execute on function public.device_remove_family_member(uuid, text, uuid) to authenticated, service_role;
