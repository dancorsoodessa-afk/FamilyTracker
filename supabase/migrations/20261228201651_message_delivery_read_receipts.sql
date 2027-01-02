-- Per-recipient message receipts. No direct client table access is granted.
create table if not exists public.device_message_receipts (
  message_id uuid not null references public.device_messages(id) on delete cascade,
  recipient_profile_id uuid not null references public.device_profiles(id) on delete cascade,
  delivered_at timestamptz,
  read_at timestamptz,
  created_at timestamptz not null default now(),
  primary key (message_id, recipient_profile_id),
  constraint device_message_receipts_read_after_delivery
    check (read_at is null or delivered_at is not null)
);

create index if not exists idx_device_message_receipts_recipient_unread
  on public.device_message_receipts(recipient_profile_id, read_at)
  where read_at is null;

alter table public.device_message_receipts enable row level security;
create policy deny_direct_access on public.device_message_receipts
  for all to anon, authenticated using (false) with check (false);
revoke all on public.device_message_receipts from public, anon, authenticated;

-- Create one pending receipt per recipient at send time.
create or replace function private.device_send_message(
  p_profile_id uuid, p_device_key text, p_conversation_id uuid, p_body text
)
returns uuid
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_id uuid;
  v_body text := trim(coalesce(p_body, ''));
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if char_length(v_body) not between 1 and 5000 then
    raise exception 'Сообщение пустое или слишком длинное';
  end if;
  if not exists (
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = v_profile
  ) then
    raise exception 'Нет доступа к этому чату';
  end if;

  insert into public.device_messages(conversation_id, sender_profile_id, body)
    values (p_conversation_id, v_profile, v_body)
    returning id into v_id;

  insert into public.device_message_receipts(message_id, recipient_profile_id)
  select v_id, member.profile_id
  from public.device_conversation_members member
  where member.conversation_id = p_conversation_id
    and member.profile_id <> v_profile
  on conflict (message_id, recipient_profile_id) do nothing;

  return v_id;
end;
$$;

-- A recipient fetching a message confirms delivery to that device.
create or replace function private.device_get_messages(
  p_profile_id uuid, p_device_key text, p_conversation_id uuid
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
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = v_profile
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
    ) order by m.created_at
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
$$;

-- Called only while the conversation is visible on the recipient device.
create or replace function private.device_mark_messages_read(
  p_profile_id uuid, p_device_key text, p_conversation_id uuid
)
returns integer
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_updated integer;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if not exists (
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = v_profile
  ) then
    raise exception 'Нет доступа к этому чату';
  end if;

  update public.device_message_receipts r
  set delivered_at = coalesce(r.delivered_at, now()),
      read_at = coalesce(r.read_at, now())
  from public.device_messages m
  where r.message_id = m.id
    and m.conversation_id = p_conversation_id
    and r.recipient_profile_id = v_profile
    and m.sender_profile_id <> v_profile
    and r.read_at is null;

  get diagnostics v_updated = row_count;
  return v_updated;
end;
$$;

create or replace function public.device_mark_messages_read(
  p_profile_id uuid, p_device_key text, p_conversation_id uuid
)
returns integer
language sql
security invoker
set search_path = public, private, pg_temp
as $$
  select private.device_mark_messages_read(p_profile_id, p_device_key, p_conversation_id);
$$;

revoke all on function private.device_send_message(uuid, text, uuid, text) from public, anon;
revoke all on function private.device_get_messages(uuid, text, uuid) from public, anon;
revoke all on function private.device_mark_messages_read(uuid, text, uuid) from public, anon;
revoke all on function public.device_send_message(uuid, text, uuid, text) from public, anon;
revoke all on function public.device_get_messages(uuid, text, uuid) from public, anon;
revoke all on function public.device_mark_messages_read(uuid, text, uuid) from public, anon;

grant execute on function public.device_send_message(uuid, text, uuid, text) to authenticated;
grant execute on function public.device_get_messages(uuid, text, uuid) to authenticated;
grant execute on function public.device_mark_messages_read(uuid, text, uuid) to authenticated;
