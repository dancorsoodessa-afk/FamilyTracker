-- Never expose a last-known coordinate after that member turns sharing off,
-- even if a client-side delete was interrupted.
drop policy if exists "family members read shared locations" on public.location_updates;
create policy "family members read shared locations"
on public.location_updates for select to authenticated
using (
  private.is_family_member(family_id)
  and exists (
    select 1 from public.family_members member
    where member.family_id = location_updates.family_id
      and member.user_id = location_updates.user_id
      and member.sharing_enabled = true
  )
);
