-- Per-participant dismissal of read messages. A close action hides a message
-- only for the participant who dismissed it; it does not erase it for the family.
create table if not exists public.device_message_dismissals (
  message_id uuid not null references public.device_messages(id) on delete cascade,
  profile_id uuid not null references public.device_profiles(id) on delete cascade,
  dismissed_at timestamptz not null default now(),
  primary key (message_id, profile_id)
);

alter table public.device_message_dismissals enable row level security;
revoke all on public.device_message_dismissals from public, anon, authenticated;

create or replace function private.device_dismiss_message(
  p_profile_id uuid, p_device_key text, p_message_id uuid
) returns boolean
language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_conversation uuid;
  v_sender uuid;
  v_read_at timestamptz;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  select conversation_id, sender_profile_id, read_at
    into v_conversation, v_sender, v_read_at
    from public.device_messages
    where id = p_message_id;
  if v_conversation is null then raise exception 'Сообщение не найдено'; end if;
  if not exists (
    select 1 from public.device_conversation_members
    where conversation_id = v_conversation and profile_id = v_profile
  ) then raise exception 'Нет доступа к этому чату'; end if;
  if v_sender = v_profile then raise exception 'Нельзя скрыть своё сообщение этой кнопкой'; end if;
  if v_read_at is null then raise exception 'Сначала прочитайте сообщение'; end if;

  insert into public.device_message_dismissals(message_id, profile_id)
  values (p_message_id, v_profile)
  on conflict (message_id, profile_id) do nothing;
  return true;
end;
$$;

create or replace function private.device_get_messages(
  p_profile_id uuid, p_device_key text, p_conversation_id uuid
) returns jsonb
language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_result jsonb;
  v_cleared timestamptz;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if not exists (
    select 1 from public.device_conversation_members
    where conversation_id = p_conversation_id and profile_id = v_profile
  ) then raise exception 'Нет доступа к этому чату'; end if;
  select cleared_at into v_cleared
    from public.device_conversation_clears
    where conversation_id = p_conversation_id and profile_id = v_profile;

  select coalesce(jsonb_agg(jsonb_build_object(
    'id', m.id, 'sender_id', m.sender_profile_id, 'sender_name', dp.display_name,
    'body', m.body, 'created_at', m.created_at,
    'delivered_at', m.delivered_at, 'read_at', m.read_at,
    'client_message_id', m.client_message_id,
    'attachment_path', m.attachment_path, 'attachment_name', m.attachment_name,
    'attachment_mime', m.attachment_mime, 'attachment_size', m.attachment_size
  ) order by m.created_at, m.id), '[]'::jsonb)
  into v_result
  from (
    select id, conversation_id, sender_profile_id, body, created_at,
      delivered_at, read_at, client_message_id,
      attachment_path, attachment_name, attachment_mime, attachment_size
    from public.device_messages
    where conversation_id = p_conversation_id
      and (v_cleared is null or created_at > v_cleared)
      and not exists (
        select 1 from public.device_message_dismissals dismissed
        where dismissed.message_id = device_messages.id
          and dismissed.profile_id = v_profile
      )
    order by created_at desc, id desc
    limit 100
  ) m
  join public.device_profiles dp on dp.id = m.sender_profile_id;
  return v_result;
end;
$$;

create or replace function public.device_dismiss_message(
  p_profile_id uuid, p_device_key text, p_message_id uuid
) returns boolean
language sql security invoker
set search_path = public, private, pg_temp
as $$ select private.device_dismiss_message(p_profile_id, p_device_key, p_message_id); $$;

create or replace function public.device_get_messages(
  p_profile_id uuid, p_device_key text, p_conversation_id uuid
) returns jsonb
language sql security invoker
set search_path = public, private, pg_temp
as $$ select private.device_get_messages(p_profile_id, p_device_key, p_conversation_id); $$;

revoke all on function private.device_dismiss_message(uuid, text, uuid) from public, anon;
grant execute on function private.device_dismiss_message(uuid, text, uuid) to authenticated;
revoke all on function public.device_dismiss_message(uuid, text, uuid) from public, anon;
grant execute on function public.device_dismiss_message(uuid, text, uuid) to authenticated;
revoke all on function private.device_get_messages(uuid, text, uuid) from public, anon;
grant execute on function private.device_get_messages(uuid, text, uuid) to authenticated;
revoke all on function public.device_get_messages(uuid, text, uuid) from public, anon;
grant execute on function public.device_get_messages(uuid, text, uuid) to authenticated;
