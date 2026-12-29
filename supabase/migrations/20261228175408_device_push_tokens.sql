create table if not exists public.device_push_tokens (
 id uuid primary key default gen_random_uuid(),
 auth_user_id uuid not null references auth.users(id) on delete cascade,
 family_id uuid not null references public.families(id) on delete cascade,
 profile_id uuid not null references public.device_profiles(id) on delete cascade,
 token text not null unique,
 platform text not null default 'android' check (platform in ('android')),
 updated_at timestamptz not null default now()
);
create index if not exists device_push_tokens_family_profile_idx on public.device_push_tokens(family_id,profile_id);
alter table public.device_push_tokens enable row level security;
revoke all on public.device_push_tokens from public,anon,authenticated;
