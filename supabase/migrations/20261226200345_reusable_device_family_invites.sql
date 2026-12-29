-- Reusable family invitations: one link/QR may onboard any number of devices
-- until the seven-day expiry. Membership remains unique per device profile.
create or replace function private.device_join_family_by_code(
  p_profile_id uuid,
  p_device_key text,
  p_invite_code text
)
returns uuid
language plpgsql
security definer
set search_path = pg_catalog, public, auth, private
as $$
declare
  v_profile uuid;
  v_family uuid;
begin
  v_profile := private.require_device_profile(p_profile_id, p_device_key);

  select family_id into v_family
  from public.family_invites
  where token_hash = encode(extensions.digest(upper(trim(p_invite_code)), 'sha256'), 'hex')
    and expires_at > now()
  for update;

  if v_family is null then
    raise exception 'Ссылка приглашения недействительна или истекла';
  end if;

  insert into public.family_members(family_id, user_id, role, sharing_enabled)
  values(v_family, auth.uid(), 'member', false)
  on conflict do nothing;

  insert into public.device_family_members(family_id, profile_id, role, sharing_enabled)
  select v_family, dp.id, 'member', false
  from public.device_profiles dp
  where dp.auth_user_id = auth.uid()
  on conflict (family_id, profile_id) do nothing;

  insert into public.device_conversation_members(conversation_id, profile_id)
  select c.id, dp.id
  from public.conversations c
  cross join public.device_profiles dp
  where c.family_id = v_family
    and c.kind = 'family'
    and dp.auth_user_id = auth.uid()
  on conflict do nothing;

  return v_family;
end;
$$;

revoke all on function private.device_join_family_by_code(uuid, text, text) from public, anon;
grant execute on function private.device_join_family_by_code(uuid, text, text) to authenticated;
