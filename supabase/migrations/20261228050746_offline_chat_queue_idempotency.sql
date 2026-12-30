
alter table public.device_messages
  add column if not exists client_message_id uuid;

create unique index if not exists device_messages_sender_client_message_id_uidx
  on public.device_messages(sender_profile_id, client_message_id)
  where client_message_id is not null;

create or replace function private.device_send_message(
  p_profile_id uuid,
  p_device_key text,
  p_conversation_id uuid,
  p_body text,
  p_client_message_id uuid
)
returns uuid
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $function$
declare
  v_profile uuid;
  v_id uuid;
  v_body text := trim(coalesce(p_body, ''));
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if p_client_message_id is null then raise exception 'Не указан идентификатор сообщения'; end if;
  if char_length(v_body) not between 1 and 5000 then
    raise exception 'Сообщение пустое или слишком длинное';
  end if;
  if not exists (
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = v_profile
  ) then
    raise exception 'Нет доступа к этому чату';
  end if;

  insert into public.device_messages(
    conversation_id, sender_profile_id, body, client_message_id
  )
  values (
    p_conversation_id, v_profile, v_body, p_client_message_id
  )
  on conflict (sender_profile_id, client_message_id)
    where client_message_id is not null
  do nothing
  returning id into v_id;

  if v_id is null then
    select id into v_id
      from public.device_messages
      where sender_profile_id = v_profile
        and client_message_id = p_client_message_id
      limit 1;
  end if;

  if v_id is null then raise exception 'Не удалось сохранить сообщение'; end if;
  return v_id;
end;
$function$;

create or replace function public.device_send_message(
  p_profile_id uuid,
  p_device_key text,
  p_conversation_id uuid,
  p_body text,
  p_client_message_id uuid
)
returns uuid
language sql
set search_path = public, private, pg_temp
as $function$
  select private.device_send_message(
    p_profile_id, p_device_key, p_conversation_id, p_body, p_client_message_id
  );
$function$;

create or replace function private.device_get_messages(
  p_profile_id uuid,
  p_device_key text,
  p_conversation_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $function$
declare
  v_profile uuid;
  v_result jsonb;
  v_cleared timestamptz;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if not exists (
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = v_profile
  ) then
    raise exception 'Нет доступа к этому чату';
  end if;
  select cleared_at into v_cleared
    from public.device_conversation_clears
    where conversation_id = p_conversation_id and profile_id = v_profile;

  select coalesce(jsonb_agg(jsonb_build_object(
    'id', m.id,
    'sender_id', m.sender_profile_id,
    'sender_name', dp.display_name,
    'body', m.body,
    'created_at', m.created_at,
    'delivered_at', m.delivered_at,
    'read_at', m.read_at,
    'client_message_id', m.client_message_id,
    'attachment_path', m.attachment_path,
    'attachment_name', m.attachment_name,
    'attachment_mime', m.attachment_mime,
    'attachment_size', m.attachment_size
  ) order by m.created_at, m.id), '[]'::jsonb)
  into v_result
  from (
    select id, conversation_id, sender_profile_id, body, created_at,
      delivered_at, read_at, client_message_id,
      attachment_path, attachment_name, attachment_mime, attachment_size
    from public.device_messages
    where conversation_id = p_conversation_id
      and (v_cleared is null or created_at > v_cleared)
    order by created_at desc, id desc
    limit 100
  ) m
  join public.device_profiles dp on dp.id = m.sender_profile_id;

  return v_result;
end;
$function$;

revoke all on function private.device_send_message(uuid, text, uuid, text, uuid) from public, anon;
grant execute on function private.device_send_message(uuid, text, uuid, text, uuid) to authenticated, service_role;
revoke all on function public.device_send_message(uuid, text, uuid, text, uuid) from public, anon;
grant execute on function public.device_send_message(uuid, text, uuid, text, uuid) to authenticated, service_role;
