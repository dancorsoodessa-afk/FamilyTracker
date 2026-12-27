-- Share safe-zone definitions across all devices in a family.
-- Geofence registration remains device-local because Android monitors each phone independently.

create table if not exists public.device_safe_zones (
  id uuid primary key,
  family_id uuid not null references public.families(id) on delete cascade,
  created_by_profile_id uuid not null references public.device_profiles(id) on delete cascade,
  name text not null check (char_length(trim(name)) between 1 and 60),
  latitude double precision not null check (latitude between -90 and 90),
  longitude double precision not null check (longitude between -180 and 180),
  radius_meters double precision not null check (radius_meters between 25 and 1000),
  enabled boolean not null default true,
  notify_on_enter boolean not null default true,
  notify_on_exit boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deleted_at timestamptz
);
create index if not exists idx_device_safe_zones_family_updated
  on public.device_safe_zones(family_id, updated_at desc);

alter table public.device_safe_zones enable row level security;
revoke all privileges on public.device_safe_zones from public, anon, authenticated;
drop policy if exists deny_direct_access on public.device_safe_zones;
create policy deny_direct_access on public.device_safe_zones
  for all to anon, authenticated using (false) with check (false);

create or replace function private.device_list_safe_zones(p_profile_id uuid,p_device_key text)
returns jsonb
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_result jsonb;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id=v_profile order by joined_at limit 1;
  if v_family is null then raise exception 'Сначала подключите семью'; end if;
  select coalesce(jsonb_agg(jsonb_build_object(
    'id',z.id,'family_id',z.family_id,'name',z.name,
    'latitude',z.latitude,'longitude',z.longitude,
    'radius_meters',z.radius_meters,'enabled',z.enabled,
    'notify_on_enter',z.notify_on_enter,'notify_on_exit',z.notify_on_exit,
    'created_at',z.created_at,'updated_at',z.updated_at,'deleted_at',z.deleted_at
  ) order by z.name),'[]'::jsonb)
  into v_result from public.device_safe_zones z where z.family_id=v_family;
  return v_result;
end;
$$;

create or replace function private.device_upsert_safe_zone(
  p_profile_id uuid,p_device_key text,p_zone_id uuid,p_name text,
  p_latitude double precision,p_longitude double precision,p_radius_meters double precision,
  p_enabled boolean,p_notify_on_enter boolean,p_notify_on_exit boolean
) returns uuid
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_id uuid; v_name text:=trim(coalesce(p_name,''));
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id=v_profile order by joined_at limit 1;
  if v_family is null then raise exception 'Сначала подключите семью'; end if;
  if p_zone_id is null then raise exception 'Не указан идентификатор зоны'; end if;
  if char_length(v_name) not between 1 and 60 then raise exception 'Название зоны: от 1 до 60 символов'; end if;
  if p_latitude is null or p_latitude not between -90 and 90
    or p_longitude is null or p_longitude not between -180 and 180 then
    raise exception 'Некорректная точка на карте';
  end if;
  if p_radius_meters is null or p_radius_meters not between 25 and 1000 then
    raise exception 'Радиус должен быть от 25 до 1000 метров';
  end if;
  insert into public.device_safe_zones as existing_zone(
    id,family_id,created_by_profile_id,name,latitude,longitude,radius_meters,
    enabled,notify_on_enter,notify_on_exit
  ) values (
    p_zone_id,v_family,v_profile,v_name,p_latitude,p_longitude,p_radius_meters,
    coalesce(p_enabled,true),coalesce(p_notify_on_enter,true),coalesce(p_notify_on_exit,true)
  )
  on conflict(id) do update set
    name=excluded.name,latitude=excluded.latitude,longitude=excluded.longitude,
    radius_meters=excluded.radius_meters,enabled=excluded.enabled,
    notify_on_enter=excluded.notify_on_enter,notify_on_exit=excluded.notify_on_exit,
    updated_at=now(),deleted_at=null
  where existing_zone.family_id=excluded.family_id
  returning id into v_id;
  if v_id is null then raise exception 'Зона не найдена в вашей семье'; end if;
  return v_id;
end;
$$;

create or replace function private.device_delete_safe_zone(
  p_profile_id uuid,p_device_key text,p_zone_id uuid
) returns boolean
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_count integer;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id=v_profile order by joined_at limit 1;
  if v_family is null then raise exception 'Сначала подключите семью'; end if;
  update public.device_safe_zones set deleted_at=now(),updated_at=now()
    where id=p_zone_id and family_id=v_family and deleted_at is null;
  get diagnostics v_count=row_count;
  return v_count=1;
end;
$$;

revoke all on function private.device_list_safe_zones(uuid,text) from public,anon;
revoke all on function private.device_upsert_safe_zone(uuid,text,uuid,text,double precision,double precision,double precision,boolean,boolean,boolean) from public,anon;
revoke all on function private.device_delete_safe_zone(uuid,text,uuid) from public,anon;
grant execute on function private.device_list_safe_zones(uuid,text) to authenticated;
grant execute on function private.device_upsert_safe_zone(uuid,text,uuid,text,double precision,double precision,double precision,boolean,boolean,boolean) to authenticated;
grant execute on function private.device_delete_safe_zone(uuid,text,uuid) to authenticated;

create or replace function public.device_list_safe_zones(p_profile_id uuid,p_device_key text)
returns jsonb language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_list_safe_zones(p_profile_id,p_device_key); $$;
create or replace function public.device_upsert_safe_zone(
  p_profile_id uuid,p_device_key text,p_zone_id uuid,p_name text,
  p_latitude double precision,p_longitude double precision,p_radius_meters double precision,
  p_enabled boolean,p_notify_on_enter boolean,p_notify_on_exit boolean
) returns uuid language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_upsert_safe_zone(
  p_profile_id,p_device_key,p_zone_id,p_name,p_latitude,p_longitude,p_radius_meters,
  p_enabled,p_notify_on_enter,p_notify_on_exit
); $$;
create or replace function public.device_delete_safe_zone(p_profile_id uuid,p_device_key text,p_zone_id uuid)
returns boolean language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_delete_safe_zone(p_profile_id,p_device_key,p_zone_id); $$;

revoke all on function public.device_list_safe_zones(uuid,text) from public,anon;
revoke all on function public.device_upsert_safe_zone(uuid,text,uuid,text,double precision,double precision,double precision,boolean,boolean,boolean) from public,anon;
revoke all on function public.device_delete_safe_zone(uuid,text,uuid) from public,anon;
grant execute on function public.device_list_safe_zones(uuid,text) to authenticated;
grant execute on function public.device_upsert_safe_zone(uuid,text,uuid,text,double precision,double precision,double precision,boolean,boolean,boolean) to authenticated;
grant execute on function public.device_delete_safe_zone(uuid,text,uuid) to authenticated;
