-- Cover the remaining foreign-key lookup columns on device_push_tokens.
-- family_id is already the leading column of device_push_tokens_family_profile_idx.
create index if not exists device_push_tokens_auth_user_id_idx
    on public.device_push_tokens (auth_user_id);

create index if not exists device_push_tokens_profile_id_idx
    on public.device_push_tokens (profile_id);
