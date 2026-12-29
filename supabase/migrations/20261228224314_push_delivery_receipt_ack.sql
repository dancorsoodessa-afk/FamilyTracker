create or replace function private.device_mark_message_delivered(
  p_profile_id uuid,
  p_device_key text,
  p_message_id uuid
)
returns boolean
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_conversation uuid;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);

  select conversation_id into v_conversation
  from public.device_messages
  where id = p_message_id;

  if v_conversation is null or not exists (
    select 1 from public.device_conversation_members
    where conversation_id = v_conversation and profile_id = v_profile
  ) then
    raise exception 'Нет доступа к этому сообщению';
  end if;

  update public.device_message_receipts r
  set delivered_at = coalesce(r.delivered_at, now())
  from public.device_messages m
  where r.message_id = m.id
    and r.message_id = p_message_id
    and r.recipient_profile_id = v_profile
    and m.sender_profile_id <> v_profile;

  return found;
end;
$$;

create or replace function public.device_mark_message_delivered(
  p_profile_id uuid,
  p_device_key text,
  p_message_id uuid
)
returns boolean
language sql
security invoker
set search_path = public, private, pg_temp
as $$
  select private.device_mark_message_delivered(p_profile_id, p_device_key, p_message_id);
$$;

revoke all on function private.device_mark_message_delivered(uuid, text, uuid) from public, anon;
revoke all on function public.device_mark_message_delivered(uuid, text, uuid) from public, anon;
grant execute on function public.device_mark_message_delivered(uuid, text, uuid) to authenticated;
