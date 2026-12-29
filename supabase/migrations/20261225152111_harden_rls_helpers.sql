-- Harden the exposed schema: keep SECURITY DEFINER authorization helpers private.
create schema if not exists private;
revoke all on schema private from public, anon;
grant usage on schema private to authenticated;

create or replace function private.is_family_member(target_family uuid)
returns boolean language sql stable security definer set search_path = public, pg_temp
as $$ select exists (
  select 1 from public.family_members
  where family_id = target_family and user_id = (select auth.uid())
); $$;

create or replace function private.shares_family_with(target_user uuid)
returns boolean language sql stable security definer set search_path = public, pg_temp
as $$ select exists (
  select 1 from public.family_members mine
  join public.family_members theirs on theirs.family_id = mine.family_id
  where mine.user_id = (select auth.uid()) and theirs.user_id = target_user
); $$;

create or replace function private.is_conversation_member(target_conversation uuid)
returns boolean language sql stable security definer set search_path = public, pg_temp
as $$ select exists (
  select 1 from public.conversation_members
  where conversation_id = target_conversation and user_id = (select auth.uid())
); $$;

grant execute on function private.is_family_member(uuid) to authenticated;
grant execute on function private.shares_family_with(uuid) to authenticated;
grant execute on function private.is_conversation_member(uuid) to authenticated;

drop policy if exists "profiles visible to shared family members" on public.profiles;
create policy "profiles visible to shared family members" on public.profiles
for select to authenticated using (id = (select auth.uid()) or private.shares_family_with(id));
drop policy if exists "users update own profile" on public.profiles;
create policy "users update own profile" on public.profiles
for update to authenticated using (id = (select auth.uid())) with check (id = (select auth.uid()));
drop policy if exists "users create own profile" on public.profiles;
create policy "users create own profile" on public.profiles
for insert to authenticated with check (id = (select auth.uid()));

drop policy if exists "family members can read their families" on public.families;
create policy "family members can read their families" on public.families
for select to authenticated using (private.is_family_member(id));
drop policy if exists "authenticated users create families" on public.families;
create policy "authenticated users create families" on public.families
for insert to authenticated with check (created_by = (select auth.uid()));

drop policy if exists "members can see family roster" on public.family_members;
create policy "members can see family roster" on public.family_members
for select to authenticated using (private.is_family_member(family_id));
drop policy if exists "users update own sharing preference" on public.family_members;
create policy "users update own sharing preference" on public.family_members
for update to authenticated using (user_id = (select auth.uid()))
with check (user_id = (select auth.uid()));

drop policy if exists "family members read shared locations" on public.location_updates;
create policy "family members read shared locations" on public.location_updates
for select to authenticated using (private.is_family_member(family_id));
drop policy if exists "users publish own location only when sharing enabled" on public.location_updates;
create policy "users publish own location only when sharing enabled" on public.location_updates
for insert to authenticated with check (
  user_id = (select auth.uid()) and exists (
    select 1 from public.family_members m
    where m.family_id = location_updates.family_id
      and m.user_id = (select auth.uid()) and m.sharing_enabled
  )
);
drop policy if exists "users update own location only when sharing enabled" on public.location_updates;
create policy "users update own location only when sharing enabled" on public.location_updates
for update to authenticated using (user_id = (select auth.uid()))
with check (
  user_id = (select auth.uid()) and exists (
    select 1 from public.family_members m
    where m.family_id = location_updates.family_id
      and m.user_id = (select auth.uid()) and m.sharing_enabled
  )
);
drop policy if exists "users delete own location" on public.location_updates;
create policy "users delete own location" on public.location_updates
for delete to authenticated using (user_id = (select auth.uid()));

drop policy if exists "members see family conversations" on public.conversations;
create policy "members see family conversations" on public.conversations
for select to authenticated using (private.is_family_member(family_id));
drop policy if exists "members see conversation roster" on public.conversation_members;
create policy "members see conversation roster" on public.conversation_members
for select to authenticated using (private.is_conversation_member(conversation_id));
drop policy if exists "conversation members read messages" on public.messages;
create policy "conversation members read messages" on public.messages
for select to authenticated using (private.is_conversation_member(conversation_id));
drop policy if exists "conversation members send own messages" on public.messages;
create policy "conversation members send own messages" on public.messages
for insert to authenticated with check (
  sender_id = (select auth.uid()) and private.is_conversation_member(conversation_id)
);

drop policy if exists "family members read SOS alerts" on public.sos_alerts;
create policy "family members read SOS alerts" on public.sos_alerts
for select to authenticated using (private.is_family_member(family_id));
drop policy if exists "members create own SOS alerts" on public.sos_alerts;
create policy "members create own SOS alerts" on public.sos_alerts
for insert to authenticated with check (
  user_id = (select auth.uid()) and private.is_family_member(family_id)
);

-- Keep the RPC endpoints SECURITY INVOKER; only their private implementation
-- runs with elevated privileges and checks auth.uid() internally.
create or replace function private.create_family_invite()
returns text language plpgsql security definer set search_path = public, pg_temp
as $$
declare fid uuid;
declare invite_code text;
begin
  select family_id into fid from public.family_members
  where user_id = (select auth.uid()) and role in ('owner','admin')
  order by joined_at limit 1;
  if fid is null then raise exception 'Нет прав владельца семьи'; end if;
  invite_code := upper(encode(gen_random_bytes(6),'hex'));
  insert into public.family_invites(family_id,token_hash,method,expires_at,created_by)
  values(fid,encode(digest(invite_code,'sha256'),'hex'),'code',now()+interval '7 days',(select auth.uid()));
  return invite_code;
end;
$$;

create or replace function private.join_family_by_code(invite_code text)
returns uuid language plpgsql security definer set search_path = public, pg_temp
as $$
declare fid uuid;
begin
  if (select auth.uid()) is null then raise exception 'Требуется вход'; end if;
  select family_id into fid from public.family_invites
  where token_hash = encode(digest(upper(trim(invite_code)),'sha256'),'hex')
    and used_at is null and expires_at > now()
  for update;
  if fid is null then raise exception 'Код недействителен или истёк'; end if;
  insert into public.family_members(family_id,user_id,role,sharing_enabled)
  values(fid,(select auth.uid()),'member',false)
  on conflict do nothing;
  update public.family_invites set used_at=now()
  where token_hash=encode(digest(upper(trim(invite_code)),'sha256'),'hex');
  return fid;
end;
$$;
grant execute on function private.create_family_invite() to authenticated;
grant execute on function private.join_family_by_code(text) to authenticated;

create or replace function public.create_family_invite()
returns text language sql security invoker set search_path = public, pg_temp
as $$ select private.create_family_invite(); $$;
create or replace function public.join_family_by_code(invite_code text)
returns uuid language sql security invoker set search_path = public, pg_temp
as $$ select private.join_family_by_code(invite_code); $$;
revoke all on function public.create_family_invite() from public, anon;
revoke all on function public.join_family_by_code(text) from public, anon;
grant execute on function public.create_family_invite() to authenticated;
grant execute on function public.join_family_by_code(text) to authenticated;

drop function if exists public.is_family_member(uuid);
drop function if exists public.shares_family_with(uuid);
drop function if exists public.is_conversation_member(uuid);
