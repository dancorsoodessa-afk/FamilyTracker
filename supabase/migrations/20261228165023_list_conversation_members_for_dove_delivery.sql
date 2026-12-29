create or replace function private.device_list_conversation_members(
  p_profile_id uuid,
  p_device_key text,
  p_conversation_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_result jsonb;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if not exists (
    select 1
    from public.device_conversation_members
    where conversation_id = p_conversation_id
      and profile_id = v_profile
  ) then
    raise exception 'Нет доступа к этому чату';
  end if;

  select coalesce(
    jsonb_agg(
      jsonb_build_object(
        'profile_id', member.profile_id,
        'display_name', profile.display_name
      )
      order by profile.display_name
    ),
    '[]'::jsonb
  )
  into v_result
  from public.device_conversation_members member
  join public.device_profiles profile on profile.id = member.profile_id
  where member.conversation_id = p_conversation_id;

  return v_result;
end;
$$;

create or replace function public.device_list_conversation_members(
  p_profile_id uuid,
  p_device_key text,
  p_conversation_id uuid
)
returns jsonb
language sql
security invoker
set search_path = public, private, pg_temp
as $$
  select private.device_list_conversation_members(p_profile_id, p_device_key, p_conversation_id);
$$;

revoke all on function public.device_list_conversation_members(uuid, text, uuid) from public, anon;
grant execute on function public.device_list_conversation_members(uuid, text, uuid) to authenticated;
