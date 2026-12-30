create table if not exists public.device_sos_dismissals (
  profile_id uuid not null references public.device_profiles(id) on delete cascade,
  family_id uuid not null,
  alert_id uuid not null references public.device_sos_alerts(id) on delete cascade,
  dismissed_at timestamptz not null default now(),
  primary key(profile_id,alert_id)
);
alter table public.device_sos_dismissals enable row level security;
revoke all on public.device_sos_dismissals from public,anon,authenticated;
drop policy if exists deny_direct_access on public.device_sos_dismissals;
create policy deny_direct_access on public.device_sos_dismissals
  for all to anon,authenticated using(false) with check(false);
create index if not exists idx_device_sos_dismissals_family on public.device_sos_dismissals(family_id,profile_id);

create or replace function private.device_dismiss_sos(p_profile_id uuid,p_device_key text,p_alert_id uuid)
returns boolean language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_alert_family uuid;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id=v_profile order by joined_at limit 1;
  if v_family is null then raise exception 'Семья не подключена'; end if;
  select family_id into v_alert_family from public.device_sos_alerts
    where id=p_alert_id and resolved_at is null;
  if v_alert_family is null or v_alert_family<>v_family then
    raise exception 'Сигнал SOS не найден в этой семье';
  end if;
  insert into public.device_sos_dismissals(profile_id,family_id,alert_id)
  values(v_profile,v_family,p_alert_id)
  on conflict(profile_id,alert_id) do nothing;
  return true;
end;
$$;
revoke all on function private.device_dismiss_sos(uuid,text,uuid) from public,anon;
grant execute on function private.device_dismiss_sos(uuid,text,uuid) to authenticated;
create or replace function public.device_dismiss_sos(p_profile_id uuid,p_device_key text,p_alert_id uuid)
returns boolean language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_dismiss_sos(p_profile_id,p_device_key,p_alert_id); $$;
revoke all on function public.device_dismiss_sos(uuid,text,uuid) from public,anon;
grant execute on function public.device_dismiss_sos(uuid,text,uuid) to authenticated;

create or replace function private.device_list_sos(p_profile_id uuid,p_device_key text)
returns jsonb language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_result jsonb;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  select family_id into v_family from public.device_family_members
    where profile_id=v_profile order by joined_at limit 1;
  select coalesce(jsonb_agg(jsonb_build_object(
    'id',s.id,'user_id',s.profile_id,'profile_id',s.profile_id,'display_name',dp.display_name,
    'message',s.message,'created_at',s.created_at,'latitude',s.latitude,'longitude',s.longitude
  ) order by s.created_at desc),'[]'::jsonb) into v_result
  from public.device_sos_alerts s
  join public.device_profiles dp on dp.id=s.profile_id
  left join public.device_sos_dismissals d on d.alert_id=s.id and d.profile_id=v_profile
  where s.family_id=v_family and s.resolved_at is null and d.alert_id is null;
  return v_result;
end;
$$;
revoke all on function private.device_list_sos(uuid,text) from public,anon;
grant execute on function private.device_list_sos(uuid,text) to authenticated;
