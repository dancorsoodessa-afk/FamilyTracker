-- Enforce location-sharing consent on the server for queued safe-zone events.
-- A client-side check alone is insufficient: an already-running worker could
-- otherwise upload a queued event after the user revoked consent.
create or replace function private.device_add_family_notification(
  p_profile_id uuid,
  p_device_key text,
  p_event_id uuid,
  p_event_type text,
  p_zone_name text,
  p_latitude double precision,
  p_longitude double precision,
  p_occurred_at timestamptz
) returns uuid
language plpgsql
security definer
set search_path=''
as $$
declare
  v_profile uuid;
  v_family uuid;
  v_name text;
  v_action text;
  v_place text;
  v_feminine boolean;
  v_sharing_enabled boolean;
  v_masculine boolean;
  v_zone text;
  v_id uuid;
  v_message text;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if p_event_type not in ('ZONE_ENTER','ZONE_EXIT') then
    raise exception 'Неизвестный тип события';
  end if;
  if p_event_id is null then
    raise exception 'Не указан идентификатор события';
  end if;

  select dfm.family_id, dp.display_name, dfm.sharing_enabled
    into v_family, v_name, v_sharing_enabled
  from public.device_family_members dfm
  join public.device_profiles dp on dp.id = dfm.profile_id
  where dfm.profile_id = v_profile
  order by dfm.joined_at
  limit 1;

  if v_family is null then
    raise exception 'Сначала подключите семью';
  end if;
  if not coalesce(v_sharing_enabled, false) then
    raise exception 'Передача геопозиции отключена';
  end if;

  v_zone := lower(left(coalesce(nullif(trim(p_zone_name), ''), 'место'), 120));
  v_feminine := lower(coalesce(v_name, '')) ~ '^(мама|дочка|дочь|бабушка|сестра|жена)( |$)';
  v_masculine := lower(coalesce(v_name, '')) ~ '^(папа|папочка|дедушка|сын|брат|муж)( |$)';

  if p_event_type = 'ZONE_EXIT' then
    v_action := case when v_feminine then 'покинула' when v_masculine then 'покинул' else 'выход из' end;
    v_place := case
      when v_zone like '%работ%' then 'работу'
      when v_zone like '%дом%' then 'дома'
      when v_zone like '%школ%' then 'школу'
      else '«' || v_zone || '»'
    end;
  else
    v_action := case when v_feminine then 'приехала' when v_masculine then 'приехал' else 'прибытие' end;
    v_place := case
      when v_zone like '%работ%' then 'на работу'
      when v_zone like '%дом%' then 'домой'
      when v_zone like '%школ%' then 'в школу'
      else 'в «' || v_zone || '»'
    end;
  end if;

  if v_action = 'выход из' then
    v_message := format('%s: выход из %s', coalesce(nullif(trim(v_name), ''), 'Участник'), v_place);
  elsif v_action = 'прибытие' then
    v_message := format('%s: прибытие %s', coalesce(nullif(trim(v_name), ''), 'Участник'), v_place);
  else
    v_message := format('%s %s %s', coalesce(nullif(trim(v_name), ''), 'Участник'), v_action, v_place);
  end if;

  insert into public.device_family_notifications(
    family_id, profile_id, event_type, message, latitude, longitude, occurred_at, source_event_id
  ) values (
    v_family, v_profile, p_event_type, v_message, p_latitude, p_longitude,
    coalesce(p_occurred_at, now()), p_event_id
  )
  on conflict (source_event_id) where source_event_id is not null
  do update set source_event_id = excluded.source_event_id
  returning id into v_id;

  return v_id;
end;
$$;

revoke all on function private.device_add_family_notification(uuid,text,uuid,text,text,double precision,double precision,timestamptz) from public,anon;
grant execute on function private.device_add_family_notification(uuid,text,uuid,text,text,double precision,double precision,timestamptz) to authenticated;

create or replace function public.device_add_family_notification(
  p_profile_id uuid,
  p_device_key text,
  p_event_id uuid,
  p_event_type text,
  p_zone_name text,
  p_latitude double precision,
  p_longitude double precision,
  p_occurred_at timestamptz
) returns uuid
language sql
security invoker
set search_path=''
as $$
  select private.device_add_family_notification(
    p_profile_id,p_device_key,p_event_id,p_event_type,p_zone_name,
    p_latitude,p_longitude,p_occurred_at
  );
$$;

revoke all on function public.device_add_family_notification(uuid,text,uuid,text,text,double precision,double precision,timestamptz) from public,anon;
grant execute on function public.device_add_family_notification(uuid,text,uuid,text,text,double precision,double precision,timestamptz) to authenticated;
