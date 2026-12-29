-- Private one-to-one conversations; members of the wider family cannot read them.
create or replace function private.create_direct_conversation(target_user uuid)
returns uuid language plpgsql security definer set search_path = public, pg_temp
as $$
declare
  caller uuid := (select auth.uid());
  fid uuid;
  cid uuid;
  pair_key text;
begin
  if caller is null then raise exception 'Требуется вход'; end if;
  if target_user = caller then raise exception 'Нельзя создать чат с самим собой'; end if;
  select mine.family_id into fid
  from public.family_members mine
  join public.family_members theirs on theirs.family_id = mine.family_id
  where mine.user_id = caller and theirs.user_id = target_user
  order by mine.joined_at limit 1;
  if fid is null then raise exception 'Пользователь не состоит с вами в одной семье'; end if;

  pair_key := least(caller::text,target_user::text) || ':' || greatest(caller::text,target_user::text) || ':' || fid::text;
  perform pg_advisory_xact_lock(hashtextextended(pair_key, 0));

  select c.id into cid
  from public.conversations c
  where c.family_id=fid and c.kind='direct'
    and exists (select 1 from public.conversation_members cm where cm.conversation_id=c.id and cm.user_id=caller)
    and exists (select 1 from public.conversation_members cm where cm.conversation_id=c.id and cm.user_id=target_user)
  limit 1;
  if cid is not null then return cid; end if;

  insert into public.conversations(family_id,kind,title)
  values(fid,'direct',null) returning id into cid;
  insert into public.conversation_members(conversation_id,user_id)
  values(cid,caller),(cid,target_user);
  return cid;
end;
$$;
grant execute on function private.create_direct_conversation(uuid) to authenticated;

create or replace function public.create_direct_conversation(target_user uuid)
returns uuid language sql security invoker set search_path=public,pg_temp
as $$ select private.create_direct_conversation(target_user); $$;
revoke all on function public.create_direct_conversation(uuid) from public,anon;
grant execute on function public.create_direct_conversation(uuid) to authenticated;

drop policy if exists "members see family conversations" on public.conversations;
create policy "members see family conversations" on public.conversations
for select to authenticated
using (
  private.is_family_member(family_id)
  and (kind = 'family' or private.is_conversation_member(id))
);
