-- Shared chat clearing and dashboard-only family events.
-- Every conversation member can clear the shared conversation for everyone.
drop policy if exists family_chat_attachments_delete on storage.objects;
create policy family_chat_attachments_delete on storage.objects
for delete to authenticated
using (bucket_id='family-chat-attachments' and private.can_access_chat_attachment(name));

create or replace function private.device_clear_conversation(
  p_profile_id uuid,p_device_key text,p_conversation_id uuid
) returns timestamptz
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_cleared timestamptz;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  if not exists(
    select 1 from public.device_conversation_members
    where conversation_id=p_conversation_id and profile_id=v_profile
  ) then
    raise exception 'Нет доступа к этому чату';
  end if;
  delete from public.device_messages where conversation_id=p_conversation_id;
  delete from public.device_conversation_clears where conversation_id=p_conversation_id;
  v_cleared:=now();
  return v_cleared;
end;
$$;

create table if not exists public.device_family_notifications (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  profile_id uuid not null references public.device_profiles(id) on delete cascade,
  event_type text not null check (event_type in ('ZONE_ENTER','ZONE_EXIT')),
  message text not null check (char_length(message) between 1 and 1000),
  latitude double precision,
  longitude double precision,
  occurred_at timestamptz not null,
  dismissed_at timestamptz
);
create index if not exists idx_device_family_notifications_active
  on public.device_family_notifications(family_id,occurred_at desc)
  where dismissed_at is null;
alter table public.device_family_notifications enable row level security;
revoke all on public.device_family_notifications from public,anon,authenticated;

create or replace function private.device_add_family_notification(
  p_profile_id uuid,p_device_key text,p_event_type text,p_zone_name text,
  p_latitude double precision,p_longitude double precision,p_occurred_at timestamptz
) returns uuid
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_name text; v_action text; v_id uuid; v_time text; v_coords text; v_message text;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  if p_event_type not in ('ZONE_ENTER','ZONE_EXIT') then raise exception 'Неизвестный тип события'; end if;
  select dfm.family_id,dp.display_name into v_family,v_name
  from public.device_family_members dfm
  join public.device_profiles dp on dp.id=dfm.profile_id
  where dfm.profile_id=v_profile
  order by dfm.joined_at limit 1;
  if v_family is null then raise exception 'Сначала подключите семью'; end if;
  v_action:=case when p_event_type='ZONE_EXIT' then 'покинул безопасную зону' else 'прибыл в безопасную зону' end;
  v_time:=to_char(coalesce(p_occurred_at,now()) at time zone 'UTC','DD.MM.YYYY HH24:MI:SS')||' UTC';
  v_coords:=case when p_latitude between -90 and 90 and p_longitude between -180 and 180
    then format('Координаты: %s, %s',round(p_latitude::numeric,6),round(p_longitude::numeric,6))
    else 'Координаты: нет данных' end;
  v_message:=format('%s %s «%s». Время события: %s. %s',
    coalesce(nullif(v_name,''),'Участник'),v_action,
    left(coalesce(nullif(trim(p_zone_name),''),'без названия'),120),v_time,v_coords);
  insert into public.device_family_notifications(
    family_id,profile_id,event_type,message,latitude,longitude,occurred_at
  ) values (
    v_family,v_profile,p_event_type,v_message,p_latitude,p_longitude,coalesce(p_occurred_at,now())
  ) returning id into v_id;
  return v_id;
end;
$$;

create or replace function private.device_list_family_notifications(
  p_profile_id uuid,p_device_key text
) returns jsonb
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_result jsonb;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id=v_profile order by joined_at limit 1;
  select coalesce(jsonb_agg(jsonb_build_object(
    'id',n.id,'event_type',n.event_type,'message',n.message,
    'created_at',n.occurred_at,'latitude',n.latitude,'longitude',n.longitude,
    'display_name',dp.display_name
  ) order by n.occurred_at desc),'[]'::jsonb)
  into v_result
  from public.device_family_notifications n
  join public.device_profiles dp on dp.id=n.profile_id
  where n.family_id=v_family and n.dismissed_at is null;
  return v_result;
end;
$$;

create or replace function private.device_dismiss_family_notification(
  p_profile_id uuid,p_device_key text,p_notification_id uuid
) returns boolean
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_rows integer;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id=v_profile order by joined_at limit 1;
  update public.device_family_notifications
    set dismissed_at=now()
    where id=p_notification_id and family_id=v_family and dismissed_at is null;
  get diagnostics v_rows=row_count;
  return v_rows>0;
end;
$$;

create or replace function private.device_resolve_sos(
  p_profile_id uuid,p_device_key text,p_alert_id uuid
) returns boolean
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_rows integer;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id=v_profile order by joined_at limit 1;
  update public.device_sos_alerts set resolved_at=now()
    where id=p_alert_id and family_id=v_family and resolved_at is null;
  get diagnostics v_rows=row_count;
  return v_rows>0;
end;
$$;

revoke all on function private.device_add_family_notification(uuid,text,text,text,double precision,double precision,timestamptz) from public,anon;
revoke all on function private.device_list_family_notifications(uuid,text) from public,anon;
revoke all on function private.device_dismiss_family_notification(uuid,text,uuid) from public,anon;
revoke all on function private.device_resolve_sos(uuid,text,uuid) from public,anon;
grant execute on function private.device_add_family_notification(uuid,text,text,text,double precision,double precision,timestamptz) to authenticated;
grant execute on function private.device_list_family_notifications(uuid,text) to authenticated;
grant execute on function private.device_dismiss_family_notification(uuid,text,uuid) to authenticated;
grant execute on function private.device_resolve_sos(uuid,text,uuid) to authenticated;

create or replace function public.device_add_family_notification(
  p_profile_id uuid,p_device_key text,p_event_type text,p_zone_name text,
  p_latitude double precision,p_longitude double precision,p_occurred_at timestamptz
) returns uuid language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_add_family_notification(p_profile_id,p_device_key,p_event_type,p_zone_name,p_latitude,p_longitude,p_occurred_at); $$;
create or replace function public.device_list_family_notifications(p_profile_id uuid,p_device_key text)
returns jsonb language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_list_family_notifications(p_profile_id,p_device_key); $$;
create or replace function public.device_dismiss_family_notification(p_profile_id uuid,p_device_key text,p_notification_id uuid)
returns boolean language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_dismiss_family_notification(p_profile_id,p_device_key,p_notification_id); $$;
create or replace function public.device_resolve_sos(p_profile_id uuid,p_device_key text,p_alert_id uuid)
returns boolean language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_resolve_sos(p_profile_id,p_device_key,p_alert_id); $$;

revoke all on function public.device_add_family_notification(uuid,text,text,text,double precision,double precision,timestamptz) from public,anon;
revoke all on function public.device_list_family_notifications(uuid,text) from public,anon;
revoke all on function public.device_dismiss_family_notification(uuid,text,uuid) from public,anon;
revoke all on function public.device_resolve_sos(uuid,text,uuid) from public,anon;
grant execute on function public.device_add_family_notification(uuid,text,text,text,double precision,double precision,timestamptz) to authenticated;
grant execute on function public.device_list_family_notifications(uuid,text) to authenticated;
grant execute on function public.device_dismiss_family_notification(uuid,text,uuid) to authenticated;
grant execute on function public.device_resolve_sos(uuid,text,uuid) to authenticated;
