-- Enable private chat-message Realtime for authenticated family accounts.
-- Realtime SELECT is limited to conversations containing a device profile owned
-- by auth.uid(); anonymous users and non-members receive no table access.

create or replace function private.device_can_read_conversation(p_conversation_id uuid)
returns boolean
language sql
stable
security definer
set search_path = pg_catalog, public, auth
as $function$
  select exists (
    select 1
    from public.device_conversation_members cm
    join public.device_profiles dp on dp.id = cm.profile_id
    where cm.conversation_id = p_conversation_id
      and dp.auth_user_id = auth.uid()
  );
$function$;

revoke all on function private.device_can_read_conversation(uuid) from public, anon;
grant execute on function private.device_can_read_conversation(uuid) to authenticated;

drop policy if exists deny_direct_access on public.device_messages;
drop policy if exists device_messages_select_conversation_members on public.device_messages;

create policy device_messages_select_conversation_members
  on public.device_messages
  for select
  to authenticated
  using (private.device_can_read_conversation(conversation_id));

revoke all on public.device_messages from public, anon;
grant select on public.device_messages to authenticated;

alter table public.device_messages replica identity full;

do $migration$
begin
  if not exists (
    select 1
    from pg_publication_tables
    where pubname = 'supabase_realtime'
      and schemaname = 'public'
      and tablename = 'device_messages'
  ) then
    alter publication supabase_realtime add table public.device_messages;
  end if;
end
$migration$;
