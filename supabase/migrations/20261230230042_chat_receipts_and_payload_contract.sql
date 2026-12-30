-- Broadcast read/delivery receipt changes to each participating device topic.
create or replace function private.broadcast_device_message_receipt_change()
returns trigger
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private, realtime
as $function$
declare
  v_conversation_id uuid;
  v_member record;
begin
  for v_conversation_id in
    select distinct m.conversation_id
    from new_rows r
    join public.device_messages m on m.id = r.message_id
  loop
    for v_member in
      select dp.id as profile_id, dp.device_key_hash
      from public.device_conversation_members cm
      join public.device_profiles dp on dp.id = cm.profile_id
      where cm.conversation_id = v_conversation_id
    loop
      perform realtime.send(
        jsonb_build_object(
          'conversation_id', v_conversation_id,
          'operation', 'RECEIPT_UPDATE'
        ),
        'message_changed',
        'device-chat:' || v_member.profile_id::text || ':' ||
          v_conversation_id::text || ':' || v_member.device_key_hash,
        true
      );
    end loop;
  end loop;

  return null;
end;
$function$;

revoke all on function private.broadcast_device_message_receipt_change() from public, anon, authenticated;

drop trigger if exists device_message_receipts_broadcast_change on public.device_message_receipts;
create trigger device_message_receipts_broadcast_change
  after update on public.device_message_receipts
  referencing new table as new_rows
  for each statement
  execute function private.broadcast_device_message_receipt_change();

-- Keep the chat RPC response aligned with the Android parser, including attachment
-- metadata and the idempotency key used to reconcile the local outbox.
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

  insert into public.device_message_receipts(message_id, recipient_profile_id)
  select m.id, v_profile
  from public.device_messages m
  where m.conversation_id = p_conversation_id
    and m.sender_profile_id <> v_profile
  on conflict (message_id, recipient_profile_id) do nothing;

  update public.device_message_receipts r
  set delivered_at = coalesce(r.delivered_at, now())
  from public.device_messages m
  where r.message_id = m.id
    and m.conversation_id = p_conversation_id
    and r.recipient_profile_id = v_profile
    and m.sender_profile_id <> v_profile;

  select coalesce(jsonb_agg(
    jsonb_build_object(
      'id', m.id,
      'sender_id', m.sender_profile_id,
      'sender_name', dp.display_name,
      'body', m.body,
      'created_at', m.created_at,
      'client_message_id', m.client_message_id,
      'attachment_path', m.attachment_path,
      'attachment_name', m.attachment_name,
      'attachment_mime', m.attachment_mime,
      'attachment_size', m.attachment_size,
      'delivery_status', case
        when m.sender_profile_id <> v_profile then null
        when coalesce(receipts.recipient_count, 0) = 0 then 'sent'
        when receipts.read_count = receipts.recipient_count then 'read'
        when receipts.delivered_count = receipts.recipient_count then 'delivered'
        else 'sent'
      end,
      'recipient_count', coalesce(receipts.recipient_count, 0),
      'delivered_count', coalesce(receipts.delivered_count, 0),
      'read_count', coalesce(receipts.read_count, 0)
    ) order by m.created_at, m.id
  ), '[]'::jsonb)
  into v_result
  from public.device_messages m
  join public.device_profiles dp on dp.id = m.sender_profile_id
  left join lateral (
    select
      count(*)::integer as recipient_count,
      count(*) filter (where r.delivered_at is not null)::integer as delivered_count,
      count(*) filter (where r.read_at is not null)::integer as read_count
    from public.device_message_receipts r
    where r.message_id = m.id
  ) receipts on true
  where m.conversation_id = p_conversation_id;

  return v_result;
end;
$function$;
