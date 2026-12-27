-- Backfill legacy generated device labels from the account's registered display name.
-- Only update accounts with exactly one device profile so shared-account members
-- keep their own per-device names.
update public.device_profiles dp
set display_name = trim(p.display_name),
    updated_at = now()
from public.profiles p
where p.id = dp.auth_user_id
  and nullif(trim(p.display_name), '') is not null
  and char_length(trim(p.display_name)) between 1 and 80
  and (dp.display_name like 'Участник-%' or dp.display_name like 'Участник %')
  and (
    select count(*)
    from public.device_profiles dp2
    where dp2.auth_user_id = dp.auth_user_id
  ) = 1;
