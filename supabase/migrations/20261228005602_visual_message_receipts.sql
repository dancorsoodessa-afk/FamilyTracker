-- Delivery and read receipts for private chat messages.
alter table public.device_messages
  add column if not exists delivered_at timestamptz,
  add column if not exists read_at timestamptz;

create index if not exists idx_device_messages_pending_receipts
  on public.device_messages(conversation_id, created_at desc)
  where delivered_at is null or read_at is null;

create or replace function private.device_get_messages(
  p_profile_id uuid, p_device_key text, p_conversation_id uuid
) returns jsonb
language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_result jsonb; v_cleared timestamptz;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if not exists (
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = v_profile
  ) then raise exception 'Нет доступа к этому чату'; end if;
  select cleared_at into v_cleared from public.device_conversation_clears
    where conversation_id = p_conversation_id and profile_id = v_profile;
  select coalesce(jsonb_agg(jsonb_build_object(
    'id', m.id, 'sender_id', m.sender_profile_id, 'sender_name', dp.display_name,
    'body', m.body, 'created_at', m.created_at,
    'delivered_at', m.delivered_at, 'read_at', m.read_at,
    'attachment_path', m.attachment_path, 'attachment_name', m.attachment_name,
    'attachment_mime', m.attachment_mime, 'attachment_size', m.attachment_size
  ) order by m.created_at, m.id), '[]'::jsonb)
  into v_result
  from (
    select id, conversation_id, sender_profile_id, body, created_at, delivered_at, read_at,
      attachment_path, attachment_name, attachment_mime, attachment_size
    from public.device_messages
    where conversation_id = p_conversation_id
      and (v_cleared is null or created_at > v_cleared)
    order by created_at desc, id desc limit 100
  ) m
  join public.device_profiles dp on dp.id = m.sender_profile_id;
  return v_result;
end;
$$;

create or replace function private.device_mark_messages_delivered(
  p_profile_id uuid, p_device_key text, p_conversation_id uuid
) returns integer
language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_count integer;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if not exists (
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = v_profile
  ) then raise exception 'Нет доступа к этому чату'; end if;
  update public.device_messages set delivered_at = now()
    where conversation_id = p_conversation_id
      and sender_profile_id <> v_profile and delivered_at is null;
  get diagnostics v_count = row_count;
  return v_count;
end;
$$;

create or replace function private.device_mark_messages_read(
  p_profile_id uuid, p_device_key text, p_conversation_id uuid
) returns integer
language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_count integer;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if not exists (
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = v_profile
  ) then raise exception 'Нет доступа к этому чату'; end if;
  update public.device_messages
    set delivered_at = coalesce(delivered_at, now()), read_at = coalesce(read_at, now())
    where conversation_id = p_conversation_id
      and sender_profile_id <> v_profile and read_at is null;
  get diagnostics v_count = row_count;
  return v_count;
end;
$$;

revoke all on function private.device_get_messages(uuid,text,uuid) from public, anon;
revoke all on function private.device_mark_messages_delivered(uuid,text,uuid) from public, anon;
revoke all on function private.device_mark_messages_read(uuid,text,uuid) from public, anon;
grant execute on function private.device_get_messages(uuid,text,uuid) to authenticated;
grant execute on function private.device_mark_messages_delivered(uuid,text,uuid) to authenticated;
grant execute on function private.device_mark_messages_read(uuid,text,uuid) to authenticated;

create or replace function public.device_get_messages(p_profile_id uuid, p_device_key text, p_conversation_id uuid)
returns jsonb language sql security invoker set search_path = public, private, pg_temp
as $$ select private.device_get_messages(p_profile_id, p_device_key, p_conversation_id); $$;

create or replace function public.device_mark_messages_delivered(p_profile_id uuid, p_device_key text, p_conversation_id uuid)
returns integer language sql security invoker set search_path = public, private, pg_temp
as $$ select private.device_mark_messages_delivered(p_profile_id, p_device_key, p_conversation_id); $$;

create or replace function public.device_mark_messages_read(p_profile_id uuid, p_device_key text, p_conversation_id uuid)
returns integer language sql security invoker set search_path = public, private, pg_temp
as $$ select private.device_mark_messages_read(p_profile_id, p_device_key, p_conversation_id); $$;

revoke all on function public.device_get_messages(uuid,text,uuid) from public, anon;
revoke all on function public.device_mark_messages_delivered(uuid,text,uuid) from public, anon;
revoke all on function public.device_mark_messages_read(uuid,text,uuid) from public, anon;
grant execute on function public.device_get_messages(uuid,text,uuid) to authenticated;
grant execute on function public.device_mark_messages_delivered(uuid,text,uuid) to authenticated;
grant execute on function public.device_mark_messages_read(uuid,text,uuid) to authenticated;
