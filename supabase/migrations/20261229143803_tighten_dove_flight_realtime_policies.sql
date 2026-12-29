-- Keep direct writes to device_dove_flights RPC-only.
drop policy if exists deny_direct_access on public.device_dove_flights;
create policy deny_direct_insert on public.device_dove_flights
  for insert to anon, authenticated with check (false);
create policy deny_direct_update on public.device_dove_flights
  for update to anon, authenticated using (false) with check (false);
create policy deny_direct_delete on public.device_dove_flights
  for delete to anon, authenticated using (false);
