-- Restore strict device_messages isolation after the superseded account-scoped
-- Realtime migration. Device-scoped Broadcast is implemented separately.
drop policy if exists device_messages_select_conversation_members on public.device_messages;
drop policy if exists deny_direct_access on public.device_messages;
create policy deny_direct_access
  on public.device_messages
  for all
  to anon, authenticated
  using (false)
  with check (false);
revoke all on public.device_messages from public, anon, authenticated;
drop function if exists private.device_can_read_conversation(uuid);
alter table public.device_messages replica identity default;

do $migration$
begin
  if exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime'
      and schemaname = 'public'
      and tablename = 'device_messages'
  ) then
    alter publication supabase_realtime drop table public.device_messages;
  end if;
end
$migration$;
