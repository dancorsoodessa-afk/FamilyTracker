create or replace function private.device_unregister_push_token(
  p_profile_id uuid,
  p_device_key text
) returns boolean
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  delete from public.device_push_tokens
  where profile_id = v_profile
    and auth_user_id = auth.uid();
  return true;
end;
$$;

create or replace function public.device_unregister_push_token(
  p_profile_id uuid,
  p_device_key text
) returns boolean
language sql
set search_path = public, private, pg_temp
as $$
  select private.device_unregister_push_token(p_profile_id, p_device_key);
$$;

revoke all on function public.device_unregister_push_token(uuid, text) from public, anon;
grant execute on function public.device_unregister_push_token(uuid, text) to authenticated;
revoke all on function private.device_unregister_push_token(uuid, text) from public, anon, authenticated;
