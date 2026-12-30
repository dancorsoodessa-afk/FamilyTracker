-- Durable offline SOS queue idempotency.
-- Each local SOS request can be retried safely after a lost network response.
alter table public.device_sos_alerts
  add column if not exists client_request_id uuid;

create unique index if not exists idx_device_sos_profile_client_request
  on public.device_sos_alerts(profile_id, client_request_id)
  where client_request_id is not null;

create or replace function private.device_send_sos_idempotent(
  p_profile_id uuid,
  p_device_key text,
  p_client_sos_id uuid,
  p_message text,
  p_latitude double precision,
  p_longitude double precision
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
  if p_client_sos_id is null then
    raise exception 'Client SOS request id is required';
  end if;

  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  select family_id into v_family
    from public.device_family_members
    where profile_id = v_profile
    order by joined_at
    limit 1;

  if v_family is null then
    raise exception 'Сначала подключите семью';
  end if;

  insert into public.device_sos_alerts(
    family_id, profile_id, client_request_id, message, latitude, longitude
  )
  values (
    v_family,
    v_profile,
    p_client_sos_id,
    coalesce(nullif(trim(p_message), ''), 'Нужна помощь'),
    p_latitude,
    p_longitude
  )
  on conflict (profile_id, client_request_id)
    where client_request_id is not null
  do update set client_request_id = excluded.client_request_id
  returning id into v_id;

  return v_id;
end;
$$;

create or replace function public.device_send_sos_idempotent(
  p_profile_id uuid,
  p_device_key text,
  p_client_sos_id uuid,
  p_message text,
  p_latitude double precision,
  p_longitude double precision
)
returns uuid
language sql
security invoker
set search_path = public, private, pg_temp
as $$
  select private.device_send_sos_idempotent(
    p_profile_id, p_device_key, p_client_sos_id,
    p_message, p_latitude, p_longitude
  );
$$;

revoke all on function private.device_send_sos_idempotent(
  uuid, text, uuid, text, double precision, double precision
) from public, anon;
grant execute on function private.device_send_sos_idempotent(
  uuid, text, uuid, text, double precision, double precision
) to authenticated;

revoke all on function public.device_send_sos_idempotent(
  uuid, text, uuid, text, double precision, double precision
) from public, anon;
grant execute on function public.device_send_sos_idempotent(
  uuid, text, uuid, text, double precision, double precision
) to authenticated;
