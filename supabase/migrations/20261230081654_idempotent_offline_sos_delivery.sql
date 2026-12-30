-- Reconcile the idempotent SOS delivery already applied to Supabase.
-- This version mirrors the production schema and is safe to re-run.
alter table public.device_sos_alerts
  add column if not exists client_event_id uuid;

create unique index if not exists idx_device_sos_profile_client_event
  on public.device_sos_alerts(profile_id, client_event_id)
  where client_event_id is not null;

create or replace function private.device_send_sos_idempotent(
  p_profile_id uuid,
  p_device_key text,
  p_message text,
  p_latitude double precision,
  p_longitude double precision,
  p_client_event_id uuid
)
returns uuid
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_family uuid;
  v_id uuid;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  if p_client_event_id is null then
    raise exception 'Не указан идентификатор сигнала SOS';
  end if;

  select family_id into v_family
    from public.device_family_members
    where profile_id = v_profile
    order by joined_at
    limit 1;

  if v_family is null then
    raise exception 'Сначала подключите семью';
  end if;

  insert into public.device_sos_alerts(
    family_id, profile_id, message, latitude, longitude, client_event_id
  )
  values (
    v_family,
    v_profile,
    coalesce(nullif(trim(p_message), ''), 'Нужна помощь'),
    p_latitude,
    p_longitude,
    p_client_event_id
  )
  on conflict (profile_id, client_event_id)
    where client_event_id is not null
  do nothing
  returning id into v_id;

  if v_id is null then
    select id into v_id
      from public.device_sos_alerts
      where profile_id = v_profile
        and client_event_id = p_client_event_id;
  end if;

  return v_id;
end;
$$;

create or replace function public.device_send_sos_idempotent(
  p_profile_id uuid,
  p_device_key text,
  p_message text,
  p_latitude double precision,
  p_longitude double precision,
  p_client_event_id uuid
)
returns uuid
language sql
security invoker
set search_path = public, private, pg_temp
as $$
  select private.device_send_sos_idempotent(
    p_profile_id, p_device_key, p_message, p_latitude,
    p_longitude, p_client_event_id
  );
$$;

revoke all on function private.device_send_sos_idempotent(
  uuid, text, text, double precision, double precision, uuid
) from public, anon;
grant execute on function private.device_send_sos_idempotent(
  uuid, text, text, double precision, double precision, uuid
) to authenticated;

revoke all on function public.device_send_sos_idempotent(
  uuid, text, text, double precision, double precision, uuid
) from public, anon;
grant execute on function public.device_send_sos_idempotent(
  uuid, text, text, double precision, double precision, uuid
) to authenticated;
