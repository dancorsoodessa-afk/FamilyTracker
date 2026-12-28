create index if not exists idx_device_message_dismissals_profile
  on public.device_message_dismissals(profile_id);

drop policy if exists deny_direct_access on public.device_message_dismissals;
create policy deny_direct_access on public.device_message_dismissals
  for all to anon, authenticated using (false) with check (false);