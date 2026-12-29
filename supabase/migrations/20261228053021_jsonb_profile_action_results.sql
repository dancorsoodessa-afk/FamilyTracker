
drop function if exists public.device_remove_family_member(uuid, text, uuid);
create function public.device_remove_family_member(
  p_profile_id uuid, p_device_key text, p_target_profile_id uuid
)
returns jsonb
language sql
set search_path = public, private, pg_temp
as $function$
  select jsonb_build_object(
    'success',
    private.device_remove_family_member(p_profile_id, p_device_key, p_target_profile_id)
  );
$function$;
revoke all on function public.device_remove_family_member(uuid, text, uuid) from public, anon;
grant execute on function public.device_remove_family_member(uuid, text, uuid) to authenticated, service_role;

drop function if exists public.device_update_profile_avatar(uuid, text, text);
create function public.device_update_profile_avatar(
  p_profile_id uuid, p_device_key text, p_avatar_key text
)
returns jsonb
language sql
set search_path = public, private, pg_temp
as $function$
  select jsonb_build_object(
    'avatar_key',
    private.device_update_profile_avatar(p_profile_id, p_device_key, p_avatar_key)
  );
$function$;
revoke all on function public.device_update_profile_avatar(uuid, text, text) from public, anon;
grant execute on function public.device_update_profile_avatar(uuid, text, text) to authenticated, service_role;
