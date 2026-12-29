-- Shared family routes. A route is visible only while its owner has location sharing enabled.
create table if not exists public.device_family_routes (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  profile_id uuid not null references public.device_profiles(id) on delete cascade,
  origin_label text not null check (char_length(trim(origin_label)) between 1 and 160),
  destination_label text not null check (char_length(trim(destination_label)) between 1 and 160),
  origin_latitude double precision not null check (origin_latitude between -90 and 90),
  origin_longitude double precision not null check (origin_longitude between -180 and 180),
  destination_latitude double precision not null check (destination_latitude between -90 and 90),
  destination_longitude double precision not null check (destination_longitude between -180 and 180),
  travel_mode text not null check (travel_mode in ('car','foot','bike')),
  route_points jsonb not null check (
    case when jsonb_typeof(route_points) = 'array'
      then jsonb_array_length(route_points) between 2 and 1500
      else false end
  ),
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (family_id, profile_id)
);
create index if not exists idx_device_family_routes_family_active
  on public.device_family_routes(family_id, updated_at desc) where is_active;
create index if not exists idx_device_family_routes_profile_id
  on public.device_family_routes(profile_id);

alter table public.device_family_routes enable row level security;
revoke all privileges on public.device_family_routes from public, anon, authenticated;
drop policy if exists deny_direct_access on public.device_family_routes;
create policy deny_direct_access on public.device_family_routes
  for all to anon, authenticated using (false) with check (false);

create or replace function private.device_upsert_family_route(
  p_profile_id uuid, p_device_key text,
  p_origin_label text, p_destination_label text,
  p_origin_latitude double precision, p_origin_longitude double precision,
  p_destination_latitude double precision, p_destination_longitude double precision,
  p_travel_mode text, p_route_points jsonb
) returns uuid
language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_family uuid;
  v_id uuid;
  v_point jsonb;
  v_lat double precision;
  v_lon double precision;
  v_origin text := trim(coalesce(p_origin_label, ''));
  v_destination text := trim(coalesce(p_destination_label, ''));
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id = v_profile and sharing_enabled order by joined_at limit 1;
  if v_family is null then
    raise exception 'Включите передачу геопозиции, чтобы делиться маршрутом';
  end if;
  if char_length(v_origin) not between 1 and 160 or char_length(v_destination) not between 1 and 160 then
    raise exception 'Укажите начальную и конечную точки маршрута';
  end if;
  if p_origin_latitude is null or p_origin_latitude not between -90 and 90
    or p_origin_longitude is null or p_origin_longitude not between -180 and 180
    or p_destination_latitude is null or p_destination_latitude not between -90 and 90
    or p_destination_longitude is null or p_destination_longitude not between -180 and 180 then
    raise exception 'Координаты маршрута некорректны';
  end if;
  if p_travel_mode not in ('car','foot','bike') then
    raise exception 'Неизвестный способ передвижения';
  end if;
  if p_route_points is null or jsonb_typeof(p_route_points) <> 'array'
    or jsonb_array_length(p_route_points) not between 2 and 1500 then
    raise exception 'Линия маршрута содержит недопустимое число точек';
  end if;
  for v_point in select value from jsonb_array_elements(p_route_points) loop
    if jsonb_typeof(v_point) <> 'object'
      or not (v_point ? 'latitude') or not (v_point ? 'longitude') then
      raise exception 'Некорректная точка линии маршрута';
    end if;
    v_lat := (v_point->>'latitude')::double precision;
    v_lon := (v_point->>'longitude')::double precision;
    if v_lat not between -90 and 90 or v_lon not between -180 and 180 then
      raise exception 'Координаты точки маршрута вне допустимого диапазона';
    end if;
  end loop;
  insert into public.device_family_routes as existing_route (
    family_id, profile_id, origin_label, destination_label,
    origin_latitude, origin_longitude, destination_latitude, destination_longitude,
    travel_mode, route_points, is_active
  ) values (
    v_family, v_profile, v_origin, v_destination,
    p_origin_latitude, p_origin_longitude, p_destination_latitude, p_destination_longitude,
    p_travel_mode, p_route_points, true
  )
  on conflict (family_id, profile_id) do update set
    origin_label = excluded.origin_label,
    destination_label = excluded.destination_label,
    origin_latitude = excluded.origin_latitude,
    origin_longitude = excluded.origin_longitude,
    destination_latitude = excluded.destination_latitude,
    destination_longitude = excluded.destination_longitude,
    travel_mode = excluded.travel_mode,
    route_points = excluded.route_points,
    is_active = true,
    updated_at = now()
  returning id into v_id;
  return v_id;
end;
$$;

create or replace function private.device_list_family_routes(p_profile_id uuid, p_device_key text)
returns jsonb language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_family uuid; v_result jsonb;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id = v_profile order by joined_at limit 1;
  if v_family is null then raise exception 'Сначала подключите семью'; end if;
  select coalesce(jsonb_agg(jsonb_build_object(
    'id', r.id, 'profile_id', r.profile_id, 'display_name', dp.display_name,
    'origin_label', r.origin_label, 'destination_label', r.destination_label,
    'origin_latitude', r.origin_latitude, 'origin_longitude', r.origin_longitude,
    'destination_latitude', r.destination_latitude, 'destination_longitude', r.destination_longitude,
    'travel_mode', r.travel_mode, 'route_points', r.route_points, 'updated_at', r.updated_at
  ) order by r.updated_at desc), '[]'::jsonb)
  into v_result
  from public.device_family_routes r
  join public.device_family_members m
    on m.family_id = r.family_id and m.profile_id = r.profile_id and m.sharing_enabled
  join public.device_profiles dp on dp.id = r.profile_id
  where r.family_id = v_family and r.is_active;
  return v_result;
end;
$$;

create or replace function private.device_delete_family_route(p_profile_id uuid, p_device_key text)
returns boolean language plpgsql security definer
set search_path = pg_catalog, public, auth, private
as $$
declare v_profile uuid; v_count integer;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  update public.device_family_routes set is_active = false, updated_at = now()
    where profile_id = v_profile and is_active;
  get diagnostics v_count = row_count;
  return v_count > 0;
end;
$$;

revoke all on function private.device_upsert_family_route(uuid,text,text,text,double precision,double precision,double precision,double precision,text,jsonb) from public, anon;
revoke all on function private.device_list_family_routes(uuid,text) from public, anon;
revoke all on function private.device_delete_family_route(uuid,text) from public, anon;
grant execute on function private.device_upsert_family_route(uuid,text,text,text,double precision,double precision,double precision,double precision,text,jsonb) to authenticated;
grant execute on function private.device_list_family_routes(uuid,text) to authenticated;
grant execute on function private.device_delete_family_route(uuid,text) to authenticated;

create or replace function public.device_upsert_family_route(
  p_profile_id uuid, p_device_key text,
  p_origin_label text, p_destination_label text,
  p_origin_latitude double precision, p_origin_longitude double precision,
  p_destination_latitude double precision, p_destination_longitude double precision,
  p_travel_mode text, p_route_points jsonb
) returns uuid language sql security invoker set search_path = public, private, pg_temp
as $$ select private.device_upsert_family_route(
  p_profile_id, p_device_key, p_origin_label, p_destination_label,
  p_origin_latitude, p_origin_longitude, p_destination_latitude, p_destination_longitude,
  p_travel_mode, p_route_points
); $$;
create or replace function public.device_list_family_routes(p_profile_id uuid, p_device_key text)
returns jsonb language sql security invoker set search_path = public, private, pg_temp
as $$ select private.device_list_family_routes(p_profile_id, p_device_key); $$;
create or replace function public.device_delete_family_route(p_profile_id uuid, p_device_key text)
returns boolean language sql security invoker set search_path = public, private, pg_temp
as $$ select private.device_delete_family_route(p_profile_id, p_device_key); $$;

revoke all on function public.device_upsert_family_route(uuid,text,text,text,double precision,double precision,double precision,double precision,text,jsonb) from public, anon;
revoke all on function public.device_list_family_routes(uuid,text) from public, anon;
revoke all on function public.device_delete_family_route(uuid,text) from public, anon;
grant execute on function public.device_upsert_family_route(uuid,text,text,text,double precision,double precision,double precision,double precision,text,jsonb) to authenticated;
grant execute on function public.device_list_family_routes(uuid,text) to authenticated;
grant execute on function public.device_delete_family_route(uuid,text) to authenticated;
