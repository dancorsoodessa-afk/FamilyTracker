-- Keep family and direct chat polling lightweight as conversations grow.
-- Return only the newest 100 messages, in chronological display order.
create or replace function private.device_get_messages(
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
        'id', m.id,
        'sender_id', m.sender_profile_id,
        'sender_name', dp.display_name,
        'body', m.body,
        'created_at', m.created_at
      )
      order by m.created_at, m.id
    ),
    '[]'::jsonb
  )
  into v_result
  from (
    select id, conversation_id, sender_profile_id, body, created_at
    from public.device_messages
    where conversation_id = p_conversation_id
    order by created_at desc, id desc
    limit 100
  ) m
  join public.device_profiles dp on dp.id = m.sender_profile_id;

  return v_result;
end;
$$;

revoke all on function private.device_get_messages(uuid, text, uuid) from public, anon;
grant execute on function private.device_get_messages(uuid, text, uuid) to authenticated;
