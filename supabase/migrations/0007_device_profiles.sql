-- Per-device family identities for one shared Supabase login.
-- Each phone keeps a random device secret locally; only its SHA-256 hash is stored here.
create table if not exists public.device_profiles (
  id uuid primary key default gen_random_uuid(),
  auth_user_id uuid not null references auth.users(id) on delete cascade,
  device_key_hash text not null,
  display_name text not null check (char_length(trim(display_name)) between 1 and 80),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (auth_user_id, device_key_hash)
);

alter table public.device_profiles enable row level security;
revoke all on public.device_profiles from anon, authenticated;

create or replace function private.register_device_profile(p_display_name text, p_device_key text)
returns uuid
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_user uuid := auth.uid();
  v_profile uuid;
  v_name text := trim(coalesce(p_display_name, ''));
  v_hash text;
begin
  if v_user is null then raise exception 'Требуется вход'; end if;
  if char_length(v_name) < 1 or char_length(v_name) > 80 then
    raise exception 'Введите имя от 1 до 80 символов';
  end if;
  if p_device_key is null or char_length(p_device_key) < 32 or char_length(p_device_key) > 200 then
    raise exception 'Недействительный ключ устройства';
  end if;
  v_hash := encode(extensions.digest(p_device_key, 'sha256'), 'hex');

  insert into public.device_profiles(auth_user_id, device_key_hash, display_name)
  values (v_user, v_hash, v_name)
  on conflict (auth_user_id, device_key_hash)
  do update set display_name = excluded.display_name, updated_at = now()
  returning id into v_profile;

  return v_profile;
end;
$$;

revoke all on function private.register_device_profile(text, text) from public, anon;
grant execute on function private.register_device_profile(text, text) to authenticated;

create or replace function public.register_device_profile(p_display_name text,p_device_key text)
returns uuid language sql security invoker set search_path=public,private,pg_temp
as $body$ select private.register_device_profile(p_display_name,p_device_key); $body$;
revoke all on function public.register_device_profile(text,text) from public,anon;
grant execute on function public.register_device_profile(text,text) to authenticated;
