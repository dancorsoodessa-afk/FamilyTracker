-- Cover foreign-key lookup paths reported by the Supabase database linter.
-- All indexes are additive and safe to apply to existing rows.
create index if not exists idx_conversation_members_user_id
  on public.conversation_members(user_id);
create index if not exists idx_conversations_family_id
  on public.conversations(family_id);
create index if not exists idx_device_conversation_members_profile_id
  on public.device_conversation_members(profile_id);
create index if not exists idx_device_location_updates_profile_id
  on public.device_location_updates(profile_id);
create index if not exists idx_device_messages_sender_profile_id
  on public.device_messages(sender_profile_id);
create index if not exists idx_device_sos_alerts_profile_id
  on public.device_sos_alerts(profile_id);
create index if not exists idx_families_created_by
  on public.families(created_by);
create index if not exists idx_family_invites_created_by
  on public.family_invites(created_by);
create index if not exists idx_location_updates_user_id
  on public.location_updates(user_id);
create index if not exists idx_messages_sender_id
  on public.messages(sender_id);
create index if not exists idx_sos_alerts_family_id
  on public.sos_alerts(family_id);
create index if not exists idx_sos_alerts_user_id
  on public.sos_alerts(user_id);
