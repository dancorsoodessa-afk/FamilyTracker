-- Device-scoped Realtime Broadcast for chat.
-- The channel topic contains profile id, conversation id, and SHA-256(device key).
-- Shared family auth.uid() alone is not sufficient to authorize personal chats.

create or replace function private.device_can_read_chat_topic(p_topic text)
returns boolean
language plpgsql
stable
security definer
set search_path = pg_catalog, public, auth
as $function$
declare
  v_profile_id uuid;
  v_conversation_id uuid;
  v_key_hash text;
begin
  if auth.uid() is null or p_topic is null then
    return false;
  end if;

  if p_topic !~ '^device-chat:[0-9a-fA-F-]{36}:[0-9a-fA-F-]{36}:[0-9a-f]{64}$' then
    return false;
  end if;

  begin
    v_profile_id := split_part(p_topic, ':', 2)::uuid;
    v_conversation_id := split_part(p_topic, ':', 3)::uuid;
  exception when invalid_text_representation then
    return false;
  end;

  v_key_hash := split_part(p_topic, ':', 4);

  return exists (
    select 1
    from public.device_profiles dp
    join public.device_conversation_members cm on cm.profile_id = dp.id
    where dp.id = v_profile_id
      and dp.auth_user_id = auth.uid()
      and dp.device_key_hash = v_key_hash
      and cm.conversation_id = v_conversation_id
  );
end;
$function$;

revoke all on function private.device_can_read_chat_topic(text) from public, anon;
grant execute on function private.device_can_read_chat_topic(text) to authenticated;

drop policy if exists device_chat_realtime_member_read on realtime.messages;
create policy device_chat_realtime_member_read
  on realtime.messages
  for select
  to authenticated
  using (
    extension = 'broadcast'
    and private.device_can_read_chat_topic((select realtime.topic()))
  );

create or replace function private.broadcast_device_message_change()
returns trigger
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private, realtime
as $function$
declare
  v_conversation_id uuid;
  v_message_id uuid;
  v_member record;
begin
  if tg_op = 'DELETE' then
    v_conversation_id := old.conversation_id;
    v_message_id := old.id;
  else
    v_conversation_id := new.conversation_id;
    v_message_id := new.id;
  end if;

  for v_member in
    select dp.id as profile_id, dp.device_key_hash
    from public.device_conversation_members cm
    join public.device_profiles dp on dp.id = cm.profile_id
    where cm.conversation_id = v_conversation_id
  loop
    perform realtime.send(
      jsonb_build_object(
        'conversation_id', v_conversation_id,
        'message_id', v_message_id,
        'operation', tg_op
      ),
      'message_changed',
      'device-chat:' || v_member.profile_id::text || ':' ||
        v_conversation_id::text || ':' || v_member.device_key_hash,
      true
    );
  end loop;

  return null;
end;
$function$;

revoke all on function private.broadcast_device_message_change() from public, anon, authenticated;

drop trigger if exists device_messages_broadcast_change on public.device_messages;
create trigger device_messages_broadcast_change
  after insert or update or delete on public.device_messages
  for each row execute function private.broadcast_device_message_change();
