create table if not exists public.device_push_tokens (
  id uuid primary key default gen_random_uuid(),
  auth_user_id uuid not null references auth.users(id) on delete cascade,
  family_id uuid not null references public.families(id) on delete cascade,
  profile_id uuid not null references public.device_profiles(id) on delete cascade,
  token text not null unique,
  platform text not null default 'android',
  updated_at timestamptz not null default now()
);

create index if not exists device_push_tokens_family_profile_idx
  on public.device_push_tokens(family_id, profile_id);
create index if not exists device_push_tokens_auth_user_id_idx
  on public.device_push_tokens(auth_user_id);
create index if not exists device_push_tokens_profile_id_idx
  on public.device_push_tokens(profile_id);

alter table public.device_push_tokens enable row level security;
revoke all on table public.device_push_tokens from public, anon, authenticated;
grant all on table public.device_push_tokens to service_role;
