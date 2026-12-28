create table if not exists public.family_gemini_key_refs (
  family_id uuid primary key references public.families(id) on delete cascade,
  vault_secret_id uuid not null unique references vault.secrets(id) on delete cascade,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.family_gemini_key_refs enable row level security;
revoke all on table public.family_gemini_key_refs from public, anon, authenticated;
grant all on table public.family_gemini_key_refs to service_role;

create or replace function public.upsert_family_gemini_key(
  p_family_id uuid,
  p_api_key text
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_secret_id uuid;
  v_name text;
begin
  if p_family_id is null then
    raise exception 'Family id is required';
  end if;
  if length(btrim(coalesce(p_api_key, ''))) < 20 or length(btrim(p_api_key)) > 512 then
    raise exception 'Gemini API key length is invalid';
  end if;
  if not exists (select 1 from public.families f where f.id = p_family_id) then
    raise exception 'Family not found';
  end if;

  v_name := 'family-gemini-' || p_family_id::text;
  select r.vault_secret_id into v_secret_id
  from public.family_gemini_key_refs r
  where r.family_id = p_family_id
  for update;

  if v_secret_id is null then
    v_secret_id := vault.create_secret(btrim(p_api_key), v_name, 'Gemini API key for one FamilyTracker family');
    insert into public.family_gemini_key_refs(family_id, vault_secret_id)
    values (p_family_id, v_secret_id)
    on conflict (family_id) do update
      set vault_secret_id = excluded.vault_secret_id,
          updated_at = now();
  else
    perform vault.update_secret(
      v_secret_id,
      btrim(p_api_key),
      v_name,
      'Gemini API key for one FamilyTracker family'
    );
    update public.family_gemini_key_refs
    set updated_at = now()
    where family_id = p_family_id;
  end if;
end;
$$;

create or replace function public.get_family_gemini_key(p_family_id uuid)
returns text
language sql
stable
security definer
set search_path = ''
as $$
  select ds.decrypted_secret
  from public.family_gemini_key_refs r
  join vault.decrypted_secrets ds on ds.id = r.vault_secret_id
  where r.family_id = p_family_id
  limit 1;
$$;

revoke all on function public.upsert_family_gemini_key(uuid, text) from public, anon, authenticated;
revoke all on function public.get_family_gemini_key(uuid) from public, anon, authenticated;
grant execute on function public.upsert_family_gemini_key(uuid, text) to service_role;
grant execute on function public.get_family_gemini_key(uuid) to service_role;
