-- Device-scoped identities for a shared family login.
-- All device data is accessed through RPCs that validate both auth.uid() and a per-installation secret.

create table if not exists public.device_family_members (
  family_id uuid not null references public.families(id) on delete cascade,
  profile_id uuid not null references public.device_profiles(id) on delete cascade,
  role text not null default 'member' check (role in ('owner','admin','member')),
  sharing_enabled boolean not null default false,
  joined_at timestamptz not null default now(),
  primary key (family_id, profile_id)
);
create table if not exists public.device_location_updates (
  family_id uuid not null references public.families(id) on delete cascade,
  profile_id uuid not null references public.device_profiles(id) on delete cascade,
  latitude double precision not null check (latitude between -90 and 90),
  longitude double precision not null check (longitude between -180 and 180),
  accuracy_m real,
  battery_percent smallint check (battery_percent between 0 and 100),
  recorded_at timestamptz not null default now(),
  primary key (family_id, profile_id)
);
create table if not exists public.device_conversation_members (
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  profile_id uuid not null references public.device_profiles(id) on delete cascade,
  primary key (conversation_id, profile_id)
);
create table if not exists public.device_messages (
  id uuid primary key default gen_random_uuid(),
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  sender_profile_id uuid not null references public.device_profiles(id) on delete cascade,
  body text not null check (char_length(body) between 1 and 5000),
  created_at timestamptz not null default now()
);
create index if not exists idx_device_messages_conversation_time
  on public.device_messages(conversation_id, created_at);
create index if not exists idx_device_profiles_auth_created
  on public.device_profiles(auth_user_id, created_at, id);
create index if not exists idx_device_family_members_profile
  on public.device_family_members(profile_id);
create index if not exists idx_device_locations_family_time
  on public.device_location_updates(family_id, recorded_at desc);
create table if not exists public.device_sos_alerts (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  profile_id uuid not null references public.device_profiles(id) on delete cascade,
  message text not null default 'Нужна помощь',
  latitude double precision,
  longitude double precision,
  created_at timestamptz not null default now(),
  resolved_at timestamptz
);
create index if not exists idx_device_sos_family_time
  on public.device_sos_alerts(family_id, created_at desc)
  where resolved_at is null;

alter table public.device_family_members enable row level security;
alter table public.device_location_updates enable row level security;
alter table public.device_conversation_members enable row level security;
alter table public.device_messages enable row level security;
alter table public.device_sos_alerts enable row level security;
revoke all on public.device_family_members, public.device_location_updates,
  public.device_conversation_members, public.device_messages, public.device_sos_alerts
  from public, anon, authenticated;

-- Preserve already-created device profiles and attach them to existing account memberships.
insert into public.device_family_members(family_id,profile_id,role,sharing_enabled)
select fm.family_id,dp.id,fm.role,
  case when dp.id=(select dp0.id from public.device_profiles dp0
    where dp0.auth_user_id=fm.user_id order by dp0.created_at,dp0.id limit 1)
    then fm.sharing_enabled else false end
from public.family_members fm
join public.device_profiles dp on dp.auth_user_id=fm.user_id
on conflict (family_id,profile_id) do nothing;

insert into public.device_conversation_members(conversation_id,profile_id)
select c.id,dfm.profile_id
from public.conversations c
join public.device_family_members dfm on dfm.family_id=c.family_id
where c.kind='family'
on conflict do nothing;

-- Keep existing chat history and SOS records, assigning legacy account activity to its first device.
insert into public.device_conversation_members(conversation_id,profile_id)
select cm.conversation_id,dp.id
from public.conversation_members cm
join lateral (
  select id from public.device_profiles
  where auth_user_id=cm.user_id order by created_at,id limit 1
) dp on true
on conflict do nothing;

insert into public.device_messages(id,conversation_id,sender_profile_id,body,created_at)
select m.id,m.conversation_id,dp.id,m.body,m.created_at
from public.messages m
join lateral (
  select id from public.device_profiles
  where auth_user_id=m.sender_id order by created_at,id limit 1
) dp on true
on conflict (id) do nothing;

insert into public.device_location_updates(family_id,profile_id,latitude,longitude,accuracy_m,battery_percent,recorded_at)
select l.family_id,dp.id,l.latitude,l.longitude,l.accuracy_m,l.battery_percent,l.recorded_at
from public.location_updates l
join lateral (
  select id from public.device_profiles
  where auth_user_id=l.user_id order by created_at,id limit 1
) dp on true
on conflict (family_id,profile_id) do update set
  latitude=excluded.latitude,longitude=excluded.longitude,accuracy_m=excluded.accuracy_m,
  battery_percent=excluded.battery_percent,recorded_at=excluded.recorded_at;

insert into public.device_sos_alerts(id,family_id,profile_id,message,latitude,longitude,created_at,resolved_at)
select s.id,s.family_id,dp.id,s.message,s.latitude,s.longitude,s.created_at,s.resolved_at
from public.sos_alerts s
join lateral (
  select id from public.device_profiles
  where auth_user_id=s.user_id order by created_at,id limit 1
) dp on true
on conflict (id) do nothing;

create schema if not exists private;
revoke all on schema private from public, anon;
grant usage on schema private to authenticated;

create or replace function private.require_device_profile(p_profile_id uuid, p_device_key text)
returns uuid
language plpgsql stable security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_id uuid;
begin
  if auth.uid() is null then raise exception 'Требуется вход'; end if;
  if p_device_key is null or length(p_device_key) < 32 then raise exception 'Недействительный ключ устройства'; end if;
  select dp.id into v_id
  from public.device_profiles dp
  where dp.id = p_profile_id
    and dp.auth_user_id = auth.uid()
    and dp.device_key_hash = encode(extensions.digest(p_device_key, 'sha256'), 'hex');
  if v_id is null then raise exception 'Профиль устройства не подтверждён. Войдите заново.'; end if;
  return v_id;
end;
$$;
revoke all on function private.require_device_profile(uuid,text) from public, anon;
grant execute on function private.require_device_profile(uuid,text) to authenticated;

-- When a device registers, copy the account's existing family memberships to that device.
create or replace function private.register_device_profile(p_display_name text, p_device_key text)
returns uuid
language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_user uuid := auth.uid(); v_profile uuid; v_name text := trim(coalesce(p_display_name,''));
begin
  if v_user is null then raise exception 'Требуется вход'; end if;
  if char_length(v_name) not between 1 and 80 then raise exception 'Введите имя от 1 до 80 символов'; end if;
  if p_device_key is null or char_length(p_device_key) not between 32 and 200 then raise exception 'Недействительный ключ устройства'; end if;
  insert into public.device_profiles(auth_user_id,device_key_hash,display_name)
  values(v_user, encode(extensions.digest(p_device_key,'sha256'),'hex'), v_name)
  on conflict (auth_user_id,device_key_hash)
  do update set display_name=excluded.display_name, updated_at=now()
  returning id into v_profile;

  insert into public.device_family_members(family_id,profile_id,role,sharing_enabled)
  select fm.family_id,v_profile,fm.role,
    case when v_profile=(select dp0.id from public.device_profiles dp0
      where dp0.auth_user_id=v_user order by dp0.created_at,dp0.id limit 1)
      then fm.sharing_enabled else false end
  from public.family_members fm where fm.user_id=v_user
  on conflict (family_id,profile_id) do update set role=excluded.role;

  insert into public.device_conversation_members(conversation_id,profile_id)
  select c.id,v_profile from public.conversations c
  join public.device_family_members dfm on dfm.family_id=c.family_id and dfm.profile_id=v_profile
  where c.kind='family'
  on conflict do nothing;

  -- If this is the account's first device, retain its legacy direct-chat access and history.
  if v_profile=(select dp0.id from public.device_profiles dp0
      where dp0.auth_user_id=v_user order by dp0.created_at,dp0.id limit 1) then
    insert into public.device_conversation_members(conversation_id,profile_id)
      select cm.conversation_id,v_profile from public.conversation_members cm
      where cm.user_id=v_user on conflict do nothing;
    insert into public.device_messages(id,conversation_id,sender_profile_id,body,created_at)
      select m.id,m.conversation_id,v_profile,m.body,m.created_at
      from public.messages m where m.sender_id=v_user on conflict (id) do nothing;
    insert into public.device_location_updates(family_id,profile_id,latitude,longitude,accuracy_m,battery_percent,recorded_at)
      select l.family_id,v_profile,l.latitude,l.longitude,l.accuracy_m,l.battery_percent,l.recorded_at
      from public.location_updates l where l.user_id=v_user
      on conflict (family_id,profile_id) do update set
        latitude=excluded.latitude,longitude=excluded.longitude,accuracy_m=excluded.accuracy_m,
        battery_percent=excluded.battery_percent,recorded_at=excluded.recorded_at;
    insert into public.device_sos_alerts(id,family_id,profile_id,message,latitude,longitude,created_at,resolved_at)
      select a.id,a.family_id,v_profile,a.message,a.latitude,a.longitude,a.created_at,a.resolved_at
      from public.sos_alerts a where a.user_id=v_user on conflict (id) do nothing;
  end if;
  return v_profile;
end;
$$;
revoke all on function private.register_device_profile(text,text) from public, anon;
grant execute on function private.register_device_profile(text,text) to authenticated;

create or replace function public.register_device_profile(p_display_name text,p_device_key text)
returns uuid language sql security invoker set search_path=public,private,pg_temp
as $body$ select private.register_device_profile(p_display_name,p_device_key); $body$;
revoke all on function public.register_device_profile(text,text) from public, anon;
grant execute on function public.register_device_profile(text,text) to authenticated;

create or replace function private.device_create_family(p_profile_id uuid,p_device_key text,p_name text)
returns uuid language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid; v_name text := trim(coalesce(p_name,''));
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  if char_length(v_name) not between 1 and 80 then raise exception 'Введите название семьи'; end if;
  insert into public.families(name,created_by) values(v_name,auth.uid()) returning id into v_family;
  insert into public.device_family_members(family_id,profile_id,role,sharing_enabled)
    select v_family,dp.id,case when dp.id=v_profile then 'owner' else 'member' end,false
    from public.device_profiles dp where dp.auth_user_id=auth.uid()
    on conflict (family_id,profile_id) do nothing;
  insert into public.device_conversation_members(conversation_id,profile_id)
    select c.id,dp.id from public.conversations c
    cross join public.device_profiles dp
    where c.family_id=v_family and c.kind='family' and dp.auth_user_id=auth.uid()
    on conflict do nothing;
  return v_family;
end; $$;

create or replace function private.device_join_family_by_code(p_profile_id uuid,p_device_key text,p_invite_code text)
returns uuid language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.family_invites
  where token_hash=encode(extensions.digest(upper(trim(p_invite_code)),'sha256'),'hex')
    and used_at is null and expires_at>now() for update;
  if v_family is null then raise exception 'Код недействителен или истёк'; end if;
  insert into public.family_members(family_id,user_id,role,sharing_enabled)
    values(v_family,auth.uid(),'member',false) on conflict do nothing;
  insert into public.device_family_members(family_id,profile_id,role,sharing_enabled)
    select v_family,dp.id,'member',false from public.device_profiles dp
    where dp.auth_user_id=auth.uid()
    on conflict (family_id,profile_id) do nothing;
  insert into public.device_conversation_members(conversation_id,profile_id)
    select c.id,dp.id from public.conversations c
    cross join public.device_profiles dp
    where c.family_id=v_family and c.kind='family' and dp.auth_user_id=auth.uid()
    on conflict do nothing;
  update public.family_invites set used_at=now()
    where token_hash=encode(extensions.digest(upper(trim(p_invite_code)),'sha256'),'hex');
  return v_family;
end; $$;

create or replace function private.device_create_family_invite(p_profile_id uuid,p_device_key text)
returns text language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid; v_code text;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id=v_profile and role in ('owner','admin') order by joined_at limit 1;
  if v_family is null then raise exception 'Нет прав владельца семьи'; end if;
  v_code := upper(encode(extensions.gen_random_bytes(6),'hex'));
  insert into public.family_invites(family_id,token_hash,method,expires_at,created_by)
    values(v_family,encode(extensions.digest(v_code,'sha256'),'hex'),'code',now()+interval '7 days',auth.uid());
  return v_code;
end; $$;

create or replace function private.device_load_family(p_profile_id uuid,p_device_key text)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_result jsonb;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select coalesce(jsonb_agg(jsonb_build_object(
    'family_id',dfm.family_id,'sharing_enabled',dfm.sharing_enabled,'family_name',f.name
  ) order by dfm.joined_at),'[]'::jsonb) into v_result
  from public.device_family_members dfm join public.families f on f.id=dfm.family_id
  where dfm.profile_id=v_profile;
  return v_result;
end; $$;

create or replace function private.device_set_sharing(p_profile_id uuid,p_device_key text,p_enabled boolean)
returns boolean language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members where profile_id=v_profile order by joined_at limit 1;
  if v_family is null then raise exception 'Сначала подключите семью'; end if;
  update public.device_family_members set sharing_enabled=p_enabled where family_id=v_family and profile_id=v_profile;
  if not p_enabled then delete from public.device_location_updates where family_id=v_family and profile_id=v_profile; end if;
  return true;
end; $$;

create or replace function private.device_list_members(p_profile_id uuid,p_device_key text)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid; v_result jsonb;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members where profile_id=v_profile order by joined_at limit 1;
  select coalesce(jsonb_agg(jsonb_build_object(
    'user_id',dp.id,'profile_id',dp.id,'display_name',dp.display_name,
    'role',dfm.role,'sharing_enabled',dfm.sharing_enabled
  ) order by dfm.joined_at),'[]'::jsonb) into v_result
  from public.device_family_members dfm join public.device_profiles dp on dp.id=dfm.profile_id
  where dfm.family_id=v_family;
  return v_result;
end; $$;

create or replace function private.device_list_locations(p_profile_id uuid,p_device_key text)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid; v_result jsonb;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members where profile_id=v_profile order by joined_at limit 1;
  select coalesce(jsonb_agg(jsonb_build_object(
    'user_id',dp.id,'profile_id',dp.id,'display_name',dp.display_name,
    'latitude',l.latitude,'longitude',l.longitude,'accuracy_m',l.accuracy_m,
    'battery_percent',l.battery_percent,'recorded_at',l.recorded_at
  ) order by l.recorded_at desc),'[]'::jsonb) into v_result
  from public.device_location_updates l
  join public.device_family_members dfm on dfm.family_id=l.family_id and dfm.profile_id=l.profile_id
  join public.device_profiles dp on dp.id=l.profile_id
  where l.family_id=v_family and dfm.sharing_enabled;
  return v_result;
end; $$;

create or replace function private.device_family_conversation_id(p_profile_id uuid,p_device_key text)
returns uuid language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid; v_id uuid;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members where profile_id=v_profile order by joined_at limit 1;
  select id into v_id from public.conversations where family_id=v_family and kind='family' limit 1;
  if v_id is null then raise exception 'Семейный чат не найден'; end if;
  insert into public.device_conversation_members(conversation_id,profile_id) values(v_id,v_profile) on conflict do nothing;
  return v_id;
end; $$;

create or replace function private.device_create_direct_conversation(p_profile_id uuid,p_device_key text,p_target_profile uuid)
returns uuid language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid; v_id uuid; v_pair text;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  if p_target_profile=v_profile then raise exception 'Нельзя создать чат с самим собой'; end if;
  select mine.family_id into v_family from public.device_family_members mine
    join public.device_family_members theirs on theirs.family_id=mine.family_id
    where mine.profile_id=v_profile and theirs.profile_id=p_target_profile limit 1;
  if v_family is null then raise exception 'Участник не найден в вашей семье'; end if;
  v_pair := least(v_profile::text,p_target_profile::text)||':'||greatest(v_profile::text,p_target_profile::text)||':'||v_family::text;
  perform pg_advisory_xact_lock(hashtextextended(v_pair,0));
  select c.id into v_id from public.conversations c
    where c.family_id=v_family and c.kind='direct'
      and exists(select 1 from public.device_conversation_members x where x.conversation_id=c.id and x.profile_id=v_profile)
      and exists(select 1 from public.device_conversation_members x where x.conversation_id=c.id and x.profile_id=p_target_profile)
    limit 1;
  if v_id is not null then return v_id; end if;
  insert into public.conversations(family_id,kind,title) values(v_family,'direct',null) returning id into v_id;
  insert into public.device_conversation_members(conversation_id,profile_id)
    values(v_id,v_profile),(v_id,p_target_profile);
  return v_id;
end; $$;

create or replace function private.device_get_messages(p_profile_id uuid,p_device_key text,p_conversation_id uuid)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_result jsonb;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  if not exists(select 1 from public.device_conversation_members where conversation_id=p_conversation_id and profile_id=v_profile) then
    raise exception 'Нет доступа к этому чату';
  end if;
  select coalesce(jsonb_agg(jsonb_build_object(
    'id',m.id,'sender_id',m.sender_profile_id,'sender_name',dp.display_name,
    'body',m.body,'created_at',m.created_at
  ) order by m.created_at),'[]'::jsonb) into v_result
  from public.device_messages m join public.device_profiles dp on dp.id=m.sender_profile_id
  where m.conversation_id=p_conversation_id;
  return v_result;
end; $$;

create or replace function private.device_send_message(p_profile_id uuid,p_device_key text,p_conversation_id uuid,p_body text)
returns uuid language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_id uuid; v_body text := trim(coalesce(p_body,''));
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  if char_length(v_body) not between 1 and 5000 then raise exception 'Сообщение пустое или слишком длинное'; end if;
  if not exists(select 1 from public.device_conversation_members where conversation_id=p_conversation_id and profile_id=v_profile) then
    raise exception 'Нет доступа к этому чату';
  end if;
  insert into public.device_messages(conversation_id,sender_profile_id,body)
    values(p_conversation_id,v_profile,v_body) returning id into v_id;
  return v_id;
end; $$;

create or replace function private.device_list_sos(p_profile_id uuid,p_device_key text)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid; v_result jsonb;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members where profile_id=v_profile order by joined_at limit 1;
  select coalesce(jsonb_agg(jsonb_build_object(
    'id',s.id,'user_id',s.profile_id,'profile_id',s.profile_id,'display_name',dp.display_name,
    'message',s.message,'created_at',s.created_at,'latitude',s.latitude,'longitude',s.longitude
  ) order by s.created_at desc),'[]'::jsonb) into v_result
  from public.device_sos_alerts s join public.device_profiles dp on dp.id=s.profile_id
  where s.family_id=v_family and s.resolved_at is null;
  return v_result;
end; $$;

create or replace function private.device_send_sos(p_profile_id uuid,p_device_key text,p_message text,p_latitude double precision,p_longitude double precision)
returns uuid language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid; v_id uuid;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members where profile_id=v_profile order by joined_at limit 1;
  if v_family is null then raise exception 'Сначала подключите семью'; end if;
  insert into public.device_sos_alerts(family_id,profile_id,message,latitude,longitude)
    values(v_family,v_profile,coalesce(nullif(trim(p_message),''),'Нужна помощь'),p_latitude,p_longitude)
    returning id into v_id;
  return v_id;
end; $$;

create or replace function private.device_upload_location(p_profile_id uuid,p_device_key text,p_latitude double precision,p_longitude double precision,p_accuracy real,p_battery smallint,p_recorded_at timestamptz)
returns boolean language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid;
begin
  v_profile := private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id=v_profile and sharing_enabled order by joined_at limit 1;
  if v_family is null then return false; end if;
  insert into public.device_location_updates(family_id,profile_id,latitude,longitude,accuracy_m,battery_percent,recorded_at)
    values(v_family,v_profile,p_latitude,p_longitude,p_accuracy,p_battery,p_recorded_at)
  on conflict(family_id,profile_id) do update set
    latitude=excluded.latitude,longitude=excluded.longitude,accuracy_m=excluded.accuracy_m,
    battery_percent=excluded.battery_percent,recorded_at=excluded.recorded_at;
  return true;
end; $$;

-- Internal routines are executable only by authenticated callers; each validates the installation secret.
revoke all on function private.device_create_family(uuid,text,text) from public,anon;
revoke all on function private.device_join_family_by_code(uuid,text,text) from public,anon;
revoke all on function private.device_create_family_invite(uuid,text) from public,anon;
revoke all on function private.device_load_family(uuid,text) from public,anon;
revoke all on function private.device_set_sharing(uuid,text,boolean) from public,anon;
revoke all on function private.device_list_members(uuid,text) from public,anon;
revoke all on function private.device_list_locations(uuid,text) from public,anon;
revoke all on function private.device_family_conversation_id(uuid,text) from public,anon;
revoke all on function private.device_create_direct_conversation(uuid,text,uuid) from public,anon;
revoke all on function private.device_get_messages(uuid,text,uuid) from public,anon;
revoke all on function private.device_send_message(uuid,text,uuid,text) from public,anon;
revoke all on function private.device_list_sos(uuid,text) from public,anon;
revoke all on function private.device_send_sos(uuid,text,text,double precision,double precision) from public,anon;
revoke all on function private.device_upload_location(uuid,text,double precision,double precision,real,smallint,timestamptz) from public,anon;
grant execute on function private.device_create_family(uuid,text,text) to authenticated;
grant execute on function private.device_join_family_by_code(uuid,text,text) to authenticated;
grant execute on function private.device_create_family_invite(uuid,text) to authenticated;
grant execute on function private.device_load_family(uuid,text) to authenticated;
grant execute on function private.device_set_sharing(uuid,text,boolean) to authenticated;
grant execute on function private.device_list_members(uuid,text) to authenticated;
grant execute on function private.device_list_locations(uuid,text) to authenticated;
grant execute on function private.device_family_conversation_id(uuid,text) to authenticated;
grant execute on function private.device_create_direct_conversation(uuid,text,uuid) to authenticated;
grant execute on function private.device_get_messages(uuid,text,uuid) to authenticated;
grant execute on function private.device_send_message(uuid,text,uuid,text) to authenticated;
grant execute on function private.device_list_sos(uuid,text) to authenticated;
grant execute on function private.device_send_sos(uuid,text,text,double precision,double precision) to authenticated;
grant execute on function private.device_upload_location(uuid,text,double precision,double precision,real,smallint,timestamptz) to authenticated;

create or replace function public.device_create_family(p_profile_id uuid,p_device_key text,p_name text)
returns uuid language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_create_family(p_profile_id,p_device_key,p_name); $$;
create or replace function public.device_join_family_by_code(p_profile_id uuid,p_device_key text,p_invite_code text)
returns uuid language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_join_family_by_code(p_profile_id,p_device_key,p_invite_code); $$;
create or replace function public.device_create_family_invite(p_profile_id uuid,p_device_key text)
returns text language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_create_family_invite(p_profile_id,p_device_key); $$;
create or replace function public.device_load_family(p_profile_id uuid,p_device_key text)
returns jsonb language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_load_family(p_profile_id,p_device_key); $$;
create or replace function public.device_set_sharing(p_profile_id uuid,p_device_key text,p_enabled boolean)
returns boolean language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_set_sharing(p_profile_id,p_device_key,p_enabled); $$;
create or replace function public.device_list_members(p_profile_id uuid,p_device_key text)
returns jsonb language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_list_members(p_profile_id,p_device_key); $$;
create or replace function public.device_list_locations(p_profile_id uuid,p_device_key text)
returns jsonb language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_list_locations(p_profile_id,p_device_key); $$;
create or replace function public.device_family_conversation_id(p_profile_id uuid,p_device_key text)
returns uuid language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_family_conversation_id(p_profile_id,p_device_key); $$;
create or replace function public.device_create_direct_conversation(p_profile_id uuid,p_device_key text,p_target_profile uuid)
returns uuid language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_create_direct_conversation(p_profile_id,p_device_key,p_target_profile); $$;
create or replace function public.device_get_messages(p_profile_id uuid,p_device_key text,p_conversation_id uuid)
returns jsonb language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_get_messages(p_profile_id,p_device_key,p_conversation_id); $$;
create or replace function public.device_send_message(p_profile_id uuid,p_device_key text,p_conversation_id uuid,p_body text)
returns uuid language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_send_message(p_profile_id,p_device_key,p_conversation_id,p_body); $$;
create or replace function public.device_list_sos(p_profile_id uuid,p_device_key text)
returns jsonb language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_list_sos(p_profile_id,p_device_key); $$;
create or replace function public.device_send_sos(p_profile_id uuid,p_device_key text,p_message text,p_latitude double precision,p_longitude double precision)
returns uuid language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_send_sos(p_profile_id,p_device_key,p_message,p_latitude,p_longitude); $$;
create or replace function public.device_upload_location(p_profile_id uuid,p_device_key text,p_latitude double precision,p_longitude double precision,p_accuracy real,p_battery smallint,p_recorded_at timestamptz)
returns boolean language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_upload_location(p_profile_id,p_device_key,p_latitude,p_longitude,p_accuracy,p_battery,p_recorded_at); $$;

revoke all on function public.device_create_family(uuid,text,text) from public,anon;
revoke all on function public.device_join_family_by_code(uuid,text,text) from public,anon;
revoke all on function public.device_create_family_invite(uuid,text) from public,anon;
revoke all on function public.device_load_family(uuid,text) from public,anon;
revoke all on function public.device_set_sharing(uuid,text,boolean) from public,anon;
revoke all on function public.device_list_members(uuid,text) from public,anon;
revoke all on function public.device_list_locations(uuid,text) from public,anon;
revoke all on function public.device_family_conversation_id(uuid,text) from public,anon;
revoke all on function public.device_create_direct_conversation(uuid,text,uuid) from public,anon;
revoke all on function public.device_get_messages(uuid,text,uuid) from public,anon;
revoke all on function public.device_send_message(uuid,text,uuid,text) from public,anon;
revoke all on function public.device_list_sos(uuid,text) from public,anon;
revoke all on function public.device_send_sos(uuid,text,text,double precision,double precision) from public,anon;
revoke all on function public.device_upload_location(uuid,text,double precision,double precision,real,smallint,timestamptz) from public,anon;
grant execute on function public.device_create_family(uuid,text,text) to authenticated;
grant execute on function public.device_join_family_by_code(uuid,text,text) to authenticated;
grant execute on function public.device_create_family_invite(uuid,text) to authenticated;
grant execute on function public.device_load_family(uuid,text) to authenticated;
grant execute on function public.device_set_sharing(uuid,text,boolean) to authenticated;
grant execute on function public.device_list_members(uuid,text) to authenticated;
grant execute on function public.device_list_locations(uuid,text) to authenticated;
grant execute on function public.device_family_conversation_id(uuid,text) to authenticated;
grant execute on function public.device_create_direct_conversation(uuid,text,uuid) to authenticated;
grant execute on function public.device_get_messages(uuid,text,uuid) to authenticated;
grant execute on function public.device_send_message(uuid,text,uuid,text) to authenticated;
grant execute on function public.device_list_sos(uuid,text) to authenticated;
grant execute on function public.device_send_sos(uuid,text,text,double precision,double precision) to authenticated;
grant execute on function public.device_upload_location(uuid,text,double precision,double precision,real,smallint,timestamptz) to authenticated;
