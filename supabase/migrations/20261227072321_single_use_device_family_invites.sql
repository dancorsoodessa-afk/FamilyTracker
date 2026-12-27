CREATE OR REPLACE FUNCTION private.device_join_family_by_code(
  p_profile_id uuid,
  p_device_key text,
  p_invite_code text
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'pg_catalog', 'public', 'auth', 'private'
AS $function$
DECLARE
  v_profile uuid;
  v_family uuid;
  v_token_hash text;
BEGIN
  v_profile := private.require_device_profile(p_profile_id, p_device_key);
  v_token_hash := encode(
    extensions.digest(upper(trim(coalesce(p_invite_code, ''))), 'sha256'),
    'hex'
  );

  -- Lock the invite row and reject expired or previously consumed codes.
  SELECT family_id
    INTO v_family
  FROM public.family_invites
  WHERE token_hash = v_token_hash
    AND used_at IS NULL
    AND expires_at > now()
  FOR UPDATE;

  IF v_family IS NULL THEN
    RAISE EXCEPTION 'Ссылка приглашения недействительна, истекла или уже использована';
  END IF;

  INSERT INTO public.family_members(family_id, user_id, role, sharing_enabled)
  VALUES (v_family, auth.uid(), 'member', false)
  ON CONFLICT DO NOTHING;

  INSERT INTO public.device_family_members(family_id, profile_id, role, sharing_enabled)
  SELECT v_family, dp.id, 'member', false
  FROM public.device_profiles dp
  WHERE dp.auth_user_id = auth.uid()
  ON CONFLICT (family_id, profile_id) DO NOTHING;

  INSERT INTO public.device_conversation_members(conversation_id, profile_id)
  SELECT c.id, dp.id
  FROM public.conversations c
  CROSS JOIN public.device_profiles dp
  WHERE c.family_id = v_family
    AND c.kind = 'family'
    AND dp.auth_user_id = auth.uid()
  ON CONFLICT (conversation_id, profile_id) DO NOTHING;

  UPDATE public.family_invites
  SET used_at = now()
  WHERE token_hash = v_token_hash
    AND used_at IS NULL;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'Код приглашения уже использован';
  END IF;

  RETURN v_family;
END;
$function$;

REVOKE ALL ON FUNCTION private.device_join_family_by_code(uuid, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION private.device_join_family_by_code(uuid, text, text) TO authenticated;
