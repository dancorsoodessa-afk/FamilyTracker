-- Allow a participant to hide any one message from their own chat view.
-- This is profile-scoped; it does not delete the message for other family members.
create or replace function private.device_dismiss_message(
  p_profile_id uuid, p_device_key text, p_message_id uuid
) returns boolean
language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_conversation uuid;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  select conversation_id
    into v_conversation
    from public.device_messages
    where id = p_message_id;

  if v_conversation is null then
    raise exception 'Сообщение не найдено';
  end if;

  if not exists (
    select 1
    from public.device_conversation_members
    where conversation_id = v_conversation
      and profile_id = v_profile
  ) then
    raise exception 'Нет доступа к этому чату';
  end if;

  insert into public.device_message_dismissals(message_id, profile_id)
  values (p_message_id, v_profile)
  on conflict (message_id, profile_id) do nothing;

  return true;
end;
$$;

revoke all on function private.device_dismiss_message(uuid, text, uuid) from public, anon;
grant execute on function private.device_dismiss_message(uuid, text, uuid) to authenticated;
