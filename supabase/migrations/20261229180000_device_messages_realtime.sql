-- Realtime delivery for device-scoped family messages (including dove flights).
-- Postgres Changes requires both publication membership and SELECT permission/RLS.
create or replace function private.can_receive_family_message(p_conversation_id uuid)
returns boolean
language sql
stable
security definer
set search_path = pg_catalog, public, auth, private
as $$
  select exists (
    select 1
    from public.conversations c
    join public.device_conversation_members dcm
      on dcm.conversation_id = c.id
    join public.device_profiles dp
      on dp.id = dcm.profile_id
    where c.id = p_conversation_id
      and c.kind = 'family'
      and dp.auth_user_id = auth.uid()
  );
$$;

revoke all on function private.can_receive_family_message(uuid) from public, anon;
grant execute on function private.can_receive_family_message(uuid) to authenticated;

grant select on public.device_messages to authenticated;
drop policy if exists family_messages_realtime_select on public.device_messages;
create policy family_messages_realtime_select
  on public.device_messages
  for select
  to authenticated
  using (private.can_receive_family_message(conversation_id));

do $$
begin
  if not exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime'
      and schemaname = 'public'
      and tablename = 'device_messages'
  ) then
    alter publication supabase_realtime add table public.device_messages;
  end if;
end
$$;
