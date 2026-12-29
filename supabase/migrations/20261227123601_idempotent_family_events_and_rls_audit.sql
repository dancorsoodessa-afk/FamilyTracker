-- Make geofence delivery retry-safe and keep public-schema denial explicit.
alter table public.device_family_notifications
  add column if not exists source_event_id uuid;

create unique index if not exists idx_device_family_notifications_source_event
  on public.device_family_notifications(source_event_id)
  where source_event_id is not null;
create index if not exists idx_device_family_notifications_profile
  on public.device_family_notifications(profile_id);
create index if not exists idx_device_conversation_clears_profile
  on public.device_conversation_clears(profile_id);

drop policy if exists deny_direct_access on public.device_family_notifications;
create policy deny_direct_access on public.device_family_notifications
  for all to anon,authenticated using (false) with check (false);
drop policy if exists deny_direct_access on public.device_conversation_clears;
create policy deny_direct_access on public.device_conversation_clears
  for all to anon,authenticated using (false) with check (false);

drop function if exists public.device_add_family_notification(uuid,text,text,text,double precision,double precision,timestamptz);
drop function if exists private.device_add_family_notification(uuid,text,text,text,double precision,double precision,timestamptz);

create or replace function private.device_add_family_notification(
  p_profile_id uuid,p_device_key text,p_event_id uuid,p_event_type text,p_zone_name text,
  p_latitude double precision,p_longitude double precision,p_occurred_at timestamptz
) returns uuid
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_name text; v_action text; v_id uuid; v_coords text; v_message text;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  if p_event_type not in ('ZONE_ENTER','ZONE_EXIT') then raise exception 'Неизвестный тип события'; end if;
  if p_event_id is null then raise exception 'Не указан идентификатор события'; end if;
  select dfm.family_id,dp.display_name into v_family,v_name
  from public.device_family_members dfm
  join public.device_profiles dp on dp.id=dfm.profile_id
  where dfm.profile_id=v_profile
  order by dfm.joined_at limit 1;
  if v_family is null then raise exception 'Сначала подключите семью'; end if;
  v_action:=case when p_event_type='ZONE_EXIT' then 'покинул безопасную зону' else 'прибыл в безопасную зону' end;
  v_coords:=case when p_latitude between -90 and 90 and p_longitude between -180 and 180
    then format('Координаты: %s, %s',round(p_latitude::numeric,6),round(p_longitude::numeric,6))
    else 'Координаты: нет данных' end;
  v_message:=format('%s %s «%s». %s',
    coalesce(nullif(v_name,''),'Участник'),v_action,
    left(coalesce(nullif(trim(p_zone_name),''),'без названия'),120),v_coords);
  insert into public.device_family_notifications(
    family_id,profile_id,event_type,message,latitude,longitude,occurred_at,source_event_id
  ) values (
    v_family,v_profile,p_event_type,v_message,p_latitude,p_longitude,coalesce(p_occurred_at,now()),p_event_id
  )
  on conflict (source_event_id) where source_event_id is not null
  do update set source_event_id=excluded.source_event_id
  returning id into v_id;
  return v_id;
end;
$$;

revoke all on function private.device_add_family_notification(uuid,text,uuid,text,text,double precision,double precision,timestamptz) from public,anon;
grant execute on function private.device_add_family_notification(uuid,text,uuid,text,text,double precision,double precision,timestamptz) to authenticated;

create or replace function public.device_add_family_notification(
  p_profile_id uuid,p_device_key text,p_event_id uuid,p_event_type text,p_zone_name text,
  p_latitude double precision,p_longitude double precision,p_occurred_at timestamptz
) returns uuid language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_add_family_notification(p_profile_id,p_device_key,p_event_id,p_event_type,p_zone_name,p_latitude,p_longitude,p_occurred_at); $$;

revoke all on function public.device_add_family_notification(uuid,text,uuid,text,text,double precision,double precision,timestamptz) from public,anon;
grant execute on function public.device_add_family_notification(uuid,text,uuid,text,text,double precision,double precision,timestamptz) to authenticated;
