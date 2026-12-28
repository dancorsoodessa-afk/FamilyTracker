-- Chat controls and secure private attachments.
create table if not exists public.device_conversation_clears (
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  profile_id uuid not null references public.device_profiles(id) on delete cascade,
  cleared_at timestamptz not null default now(),
  primary key (conversation_id, profile_id)
);
alter table public.device_conversation_clears enable row level security;
revoke all on public.device_conversation_clears from public, anon, authenticated;

alter table public.device_messages
  add column if not exists attachment_path text,
  add column if not exists attachment_name text,
  add column if not exists attachment_mime text,
  add column if not exists attachment_size bigint;

insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values ('family-chat-attachments','family-chat-attachments',false,52428800,null)
on conflict (id) do update set public=false,file_size_limit=52428800,allowed_mime_types=null;

create or replace function private.can_access_chat_attachment(p_name text)
returns boolean
language plpgsql
stable
security definer
set search_path=pg_catalog,public,auth,private,storage
as $$
declare
  v_parts text[];
  v_family uuid;
  v_conversation uuid;
begin
  if auth.uid() is null or p_name is null then return false; end if;
  v_parts := storage.foldername(p_name);
  if coalesce(array_length(v_parts,1),0) < 2 then return false; end if;
  begin
    v_family := v_parts[1]::uuid;
    v_conversation := v_parts[2]::uuid;
  exception when others then
    return false;
  end;
  return exists (
    select 1
    from public.conversations c
    join public.device_conversation_members cm on cm.conversation_id=c.id
    join public.device_profiles dp on dp.id=cm.profile_id
    where c.id=v_conversation
      and c.family_id=v_family
      and dp.auth_user_id=auth.uid()
  );
end;
$$;
revoke all on function private.can_access_chat_attachment(text) from public,anon;
grant execute on function private.can_access_chat_attachment(text) to authenticated;

drop policy if exists family_chat_attachments_read on storage.objects;
create policy family_chat_attachments_read on storage.objects
for select to authenticated
using (bucket_id='family-chat-attachments' and private.can_access_chat_attachment(name));

drop policy if exists family_chat_attachments_insert on storage.objects;
create policy family_chat_attachments_insert on storage.objects
for insert to authenticated
with check (bucket_id='family-chat-attachments' and private.can_access_chat_attachment(name));

create or replace function private.device_clear_conversation(
  p_profile_id uuid,p_device_key text,p_conversation_id uuid
) returns timestamptz
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_cleared timestamptz;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  if not exists(select 1 from public.device_conversation_members
    where conversation_id=p_conversation_id and profile_id=v_profile) then
    raise exception 'Нет доступа к этому чату';
  end if;
  insert into public.device_conversation_clears(conversation_id,profile_id,cleared_at)
  values(p_conversation_id,v_profile,now())
  on conflict(conversation_id,profile_id) do update set cleared_at=excluded.cleared_at
  returning cleared_at into v_cleared;
  return v_cleared;
end;
$$;

create or replace function private.device_send_attachment(
  p_profile_id uuid,p_device_key text,p_conversation_id uuid,
  p_path text,p_file_name text,p_mime text,p_size bigint
) returns uuid
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_family uuid; v_id uuid; v_name text;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  select c.family_id into v_family
  from public.conversations c
  join public.device_conversation_members cm on cm.conversation_id=c.id and cm.profile_id=v_profile
  where c.id=p_conversation_id;
  if v_family is null then raise exception 'Нет доступа к этому чату'; end if;
  v_name:=left(trim(coalesce(p_file_name,'')),255);
  if v_name='' or p_size<1 or p_size>52428800 then raise exception 'Недопустимый размер или имя файла'; end if;
  if p_path !~ ('^'||v_family::text||'/'||p_conversation_id::text||'/[A-Fa-f0-9-]{36}$') then
    raise exception 'Недопустимый путь вложения';
  end if;
  if not exists(select 1 from storage.objects where bucket_id='family-chat-attachments' and name=p_path) then
    raise exception 'Файл не найден в хранилище';
  end if;
  insert into public.device_messages(conversation_id,sender_profile_id,body,attachment_path,attachment_name,attachment_mime,attachment_size)
  values(p_conversation_id,v_profile,'Вложение: '||v_name,p_path,v_name,left(coalesce(p_mime,'application/octet-stream'),127),p_size)
  returning id into v_id;
  return v_id;
end;
$$;

create or replace function private.device_get_messages(
  p_profile_id uuid,p_device_key text,p_conversation_id uuid
) returns jsonb
language plpgsql security definer
set search_path=pg_catalog,public,auth,private
as $$
declare v_profile uuid; v_result jsonb; v_cleared timestamptz;
begin
  v_profile:=private.require_device_profile(p_profile_id,p_device_key);
  if not exists(select 1 from public.device_conversation_members
    where conversation_id=p_conversation_id and profile_id=v_profile) then
    raise exception 'Нет доступа к этому чату';
  end if;
  select cleared_at into v_cleared from public.device_conversation_clears
    where conversation_id=p_conversation_id and profile_id=v_profile;
  select coalesce(jsonb_agg(jsonb_build_object(
    'id',m.id,'sender_id',m.sender_profile_id,'sender_name',dp.display_name,
    'body',m.body,'created_at',m.created_at,
    'attachment_path',m.attachment_path,'attachment_name',m.attachment_name,
    'attachment_mime',m.attachment_mime,'attachment_size',m.attachment_size
  ) order by m.created_at,m.id),'[]'::jsonb)
  into v_result
  from (
    select id,conversation_id,sender_profile_id,body,created_at,
      attachment_path,attachment_name,attachment_mime,attachment_size
    from public.device_messages
    where conversation_id=p_conversation_id
      and (v_cleared is null or created_at>v_cleared)
    order by created_at desc,id desc limit 100
  ) m
  join public.device_profiles dp on dp.id=m.sender_profile_id;
  return v_result;
end;
$$;

revoke all on function private.device_clear_conversation(uuid,text,uuid) from public,anon;
revoke all on function private.device_send_attachment(uuid,text,uuid,text,text,text,bigint) from public,anon;
revoke all on function private.device_get_messages(uuid,text,uuid) from public,anon;
grant execute on function private.device_clear_conversation(uuid,text,uuid) to authenticated;
grant execute on function private.device_send_attachment(uuid,text,uuid,text,text,text,bigint) to authenticated;
grant execute on function private.device_get_messages(uuid,text,uuid) to authenticated;

create or replace function public.device_clear_conversation(p_profile_id uuid,p_device_key text,p_conversation_id uuid)
returns timestamptz language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_clear_conversation(p_profile_id,p_device_key,p_conversation_id); $$;
create or replace function public.device_send_attachment(p_profile_id uuid,p_device_key text,p_conversation_id uuid,p_path text,p_file_name text,p_mime text,p_size bigint)
returns uuid language sql security invoker set search_path=public,private,pg_temp
as $$ select private.device_send_attachment(p_profile_id,p_device_key,p_conversation_id,p_path,p_file_name,p_mime,p_size); $$;

revoke all on function public.device_clear_conversation(uuid,text,uuid) from public,anon;
revoke all on function public.device_send_attachment(uuid,text,uuid,text,text,text,bigint) from public,anon;
grant execute on function public.device_clear_conversation(uuid,text,uuid) to authenticated;
grant execute on function public.device_send_attachment(uuid,text,uuid,text,text,text,bigint) to authenticated;
