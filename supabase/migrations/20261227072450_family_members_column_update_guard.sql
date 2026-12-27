-- Prevent authenticated members from changing their own role or family membership.
REVOKE UPDATE ON TABLE public.family_members FROM PUBLIC, anon, authenticated;
REVOKE UPDATE (family_id, user_id, role, sharing_enabled, joined_at)
  ON TABLE public.family_members FROM PUBLIC, anon, authenticated;
GRANT UPDATE (sharing_enabled) ON TABLE public.family_members TO authenticated;
