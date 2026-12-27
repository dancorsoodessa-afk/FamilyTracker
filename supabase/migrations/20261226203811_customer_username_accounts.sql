-- Separate customer usernames. Passwords remain in Supabase Auth only.
create table if not exists public.customer_usernames (
  username text primary key check (username ~ '^[a-z0-9._-]{3,32}$'),
  auth_user_id uuid not null unique references auth.users(id) on delete cascade,
  created_at timestamptz not null default now()
);
alter table public.customer_usernames enable row level security;
revoke all on public.customer_usernames from public, anon, authenticated;
comment on table public.customer_usernames is
  'Private username-to-auth-user mapping. Accessed only by customer-auth Edge Function using server credentials.';
