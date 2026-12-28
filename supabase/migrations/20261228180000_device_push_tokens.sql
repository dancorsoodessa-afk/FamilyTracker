create table if not exists public.device_push_tokens (
 id uuid primary key default gen_random_uuid(),
 auth_user_id uuid not null references auth.users(id) on delete cascade,
 family_id uuid not null references public.families(id) on delete cascade,
 profile_id uuid not null references public.device_profiles(id) on delete cascade,
 token text not null unique,
 platform text not null default 'android' check (platform in ('android')),
 updated_at timestamptz not null default now()
);
create index if not exists device_push_tokens_family_profile_idx on public.device_push_tokens(family_id,profile_id);
alter table public.device_push_tokens enable row level security;
revoke all on public.device_push_tokens from public,anon,authenticated;

create or replace function private.device_register_push_token(p_profile_id uuid,p_device_key text,p_fcm_token text)
returns boolean language plpgsql security definer
set search_path to 'pg_catalog','public','auth','private'
as $function$
declare v_profile uuid; v_family uuid;
begin
 v_profile := private.require_device_profile(p_profile_id,p_device_key);
 if p_fcm_token is null or char_length(p_fcm_token)<100 or char_length(p_fcm_token)>4096 then
  raise exception 'Недействительный токен уведомлений';
 end if;
 select family_id into v_family from public.device_family_members where profile_id=v_profile order by joined_at limit 1;
 if v_family is null then raise exception 'Сначала подключите семью'; end if;
 insert into public.device_push_tokens(auth_user_id,family_id,profile_id,token,platform,updated_at)
 values(auth.uid(),v_family,v_profile,p_fcm_token,'android',now())
 on conflict(token) do update set auth_user_id=excluded.auth_user_id,family_id=excluded.family_id,
 profile_id=excluded.profile_id,platform=excluded.platform,updated_at=now();
 return true;
end; $function$;

create or replace function public.device_register_push_token(p_profile_id uuid,p_device_key text,p_fcm_token text)
returns boolean language sql security invoker set search_path to public,private,pg_temp
as $body$ select private.device_register_push_token(p_profile_id,p_device_key,p_fcm_token); $body$;
revoke all on function private.device_register_push_token(uuid,text,text) from public,anon;
grant execute on function private.device_register_push_token(uuid,text,text) to authenticated;
revoke all on function public.device_register_push_token(uuid,text,text) from public,anon;
grant execute on function public.device_register_push_token(uuid,text,text) to authenticated;
