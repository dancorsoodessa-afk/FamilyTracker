-- FamilyTracker runtime additions: automatic owner membership, family chat, SOS.
create table if not exists public.sos_alerts (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  message text not null default 'Нужна помощь',
  latitude double precision,
  longitude double precision,
  created_at timestamptz not null default now(),
  resolved_at timestamptz
);
alter table public.sos_alerts enable row level security;

create policy "family members read SOS alerts"
on public.sos_alerts for select to authenticated
using (public.is_family_member(family_id));

create policy "members create own SOS alerts"
on public.sos_alerts for insert to authenticated
with check (user_id = auth.uid() and public.is_family_member(family_id));

create or replace function public.bootstrap_family()
returns trigger language plpgsql security definer set search_path = public, pg_temp
as $$
declare conversation_id uuid;
begin
  insert into public.family_members(family_id,user_id,role,sharing_enabled)
  values(new.id,new.created_by,'owner',false)
  on conflict do nothing;
  insert into public.conversations(family_id,kind,title)
  values(new.id,'family',new.name)
  returning id into conversation_id;
  insert into public.conversation_members(conversation_id,user_id)
  values(conversation_id,new.created_by)
  on conflict do nothing;
  return new;
end;
$$;
drop trigger if exists on_family_created_bootstrap on public.families;
create trigger on_family_created_bootstrap after insert on public.families
for each row execute function public.bootstrap_family();

create or replace function public.bootstrap_profile()
returns trigger language plpgsql security definer set search_path = public, pg_temp
as $$
begin
  insert into public.profiles(id,display_name)
  values(new.id,coalesce(new.raw_user_meta_data->>'display_name',''))
  on conflict (id) do nothing;
  return new;
end;
$$;
drop trigger if exists on_auth_user_created_profile on auth.users;
create trigger on_auth_user_created_profile after insert on auth.users
for each row execute function public.bootstrap_profile();

-- SECURITY DEFINER helpers are callable only by signed-in users, and always
-- derive the caller identity from auth.uid() inside their function bodies.
revoke all on function public.is_family_member(uuid) from public, anon;
revoke all on function public.shares_family_with(uuid) from public, anon;
revoke all on function public.is_conversation_member(uuid) from public, anon;
grant execute on function public.is_family_member(uuid) to authenticated;
grant execute on function public.shares_family_with(uuid) to authenticated;
grant execute on function public.is_conversation_member(uuid) to authenticated;
revoke all on function public.bootstrap_family() from public, anon, authenticated;
revoke all on function public.bootstrap_profile() from public, anon, authenticated;

grant select, insert, update on public.profiles to authenticated;
grant select, insert on public.families to authenticated;
grant select, insert on public.family_members to authenticated;
grant select, insert, update on public.location_updates to authenticated;
grant select, insert on public.conversations to authenticated;
grant select, insert on public.conversation_members to authenticated;
grant select, insert on public.messages to authenticated;
grant select, insert on public.sos_alerts to authenticated;

-- Keep family chat membership in sync when invitees join.
create or replace function public.add_member_to_family_chat()
returns trigger language plpgsql security definer set search_path = public, pg_temp
as $$
begin
  insert into public.conversation_members(conversation_id,user_id)
  select c.id,new.user_id from public.conversations c
  where c.family_id = new.family_id and c.kind = 'family'
  on conflict do nothing;
  return new;
end;
$$;
drop trigger if exists on_family_member_added_chat on public.family_members;
create trigger on_family_member_added_chat after insert on public.family_members
for each row execute function public.add_member_to_family_chat();

create or replace function public.create_family_invite()
returns text language plpgsql security definer set search_path = public, pg_temp
as $$
declare fid uuid;
declare invite_code text;
begin
  select family_id into fid from public.family_members
  where user_id = auth.uid() and role in ('owner','admin')
  order by joined_at limit 1;
  if fid is null then raise exception 'Нет прав владельца семьи'; end if;
  invite_code := upper(encode(gen_random_bytes(6),'hex'));
  insert into public.family_invites(family_id,token_hash,method,expires_at,created_by)
  values(fid,encode(digest(invite_code,'sha256'),'hex'),'code',now()+interval '7 days',auth.uid());
  return invite_code;
end;
$$;

create or replace function public.join_family_by_code(invite_code text)
returns uuid language plpgsql security definer set search_path = public, pg_temp
as $$
declare fid uuid;
begin
  if auth.uid() is null then raise exception 'Требуется вход'; end if;
  select family_id into fid from public.family_invites
  where token_hash = encode(digest(upper(trim(invite_code)),'sha256'),'hex')
    and used_at is null and expires_at > now()
  for update;
  if fid is null then raise exception 'Код недействителен или истёк'; end if;
  insert into public.family_members(family_id,user_id,role,sharing_enabled)
  values(fid,auth.uid(),'member',false)
  on conflict do nothing;
  update public.family_invites set used_at=now()
  where token_hash=encode(digest(upper(trim(invite_code)),'sha256'),'hex');
  return fid;
end;
$$;
revoke all on function public.add_member_to_family_chat() from public, anon, authenticated;
revoke all on function public.create_family_invite() from public, anon;
revoke all on function public.join_family_by_code(text) from public, anon;
grant execute on function public.create_family_invite() to authenticated;
grant execute on function public.join_family_by_code(text) to authenticated;

-- A member can erase their own last known point when they disable sharing.
drop policy if exists "users delete own location" on public.location_updates;
create policy "users delete own location"
on public.location_updates for delete to authenticated
using (user_id = auth.uid());
grant delete on public.location_updates to authenticated;
