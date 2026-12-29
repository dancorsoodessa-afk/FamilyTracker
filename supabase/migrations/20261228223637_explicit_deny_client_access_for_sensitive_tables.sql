do $$
begin
  if not exists (
    select 1 from pg_policies
    where schemaname = 'public' and tablename = 'family_gemini_key_refs'
      and policyname = 'deny_client_access_to_family_gemini_key_refs'
  ) then
    create policy deny_client_access_to_family_gemini_key_refs
      on public.family_gemini_key_refs
      for all to anon, authenticated
      using (false) with check (false);
  end if;

  if not exists (
    select 1 from pg_policies
    where schemaname = 'public' and tablename = 'device_push_tokens'
      and policyname = 'deny_client_access_to_device_push_tokens'
  ) then
    create policy deny_client_access_to_device_push_tokens
      on public.device_push_tokens
      for all to anon, authenticated
      using (false) with check (false);
  end if;

  if not exists (
    select 1 from pg_policies
    where schemaname = 'public' and tablename = 'customer_usernames'
      and policyname = 'deny_client_access_to_customer_usernames'
  ) then
    create policy deny_client_access_to_customer_usernames
      on public.customer_usernames
      for all to anon, authenticated
      using (false) with check (false);
  end if;
end;
$$;
