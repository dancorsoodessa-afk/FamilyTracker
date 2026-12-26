-- Make the no-direct-table-access design explicit.
-- All application reads/writes go through SECURITY DEFINER RPCs owned by postgres.
-- The RPC owner has BYPASSRLS; these policies deny direct access to anon/authenticated.
create policy deny_direct_access on public.device_conversation_members
  for all to anon, authenticated using (false) with check (false);
create policy deny_direct_access on public.device_family_members
  for all to anon, authenticated using (false) with check (false);
create policy deny_direct_access on public.device_location_updates
  for all to anon, authenticated using (false) with check (false);
create policy deny_direct_access on public.device_messages
  for all to anon, authenticated using (false) with check (false);
create policy deny_direct_access on public.device_profiles
  for all to anon, authenticated using (false) with check (false);
create policy deny_direct_access on public.device_sos_alerts
  for all to anon, authenticated using (false) with check (false);
create policy deny_direct_access on public.family_invites
  for all to anon, authenticated using (false) with check (false);
