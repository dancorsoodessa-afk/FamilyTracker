create table if not exists public.family_daily_poem_cache (
  poem_number integer primary key check (poem_number between 1 and 178),
  persian_text text not null,
  russian_translation text not null,
  source_url text not null,
  updated_at timestamptz not null default now()
);
alter table public.family_daily_poem_cache enable row level security;
drop policy if exists deny_direct_access on public.family_daily_poem_cache;
create policy deny_direct_access on public.family_daily_poem_cache
  for all to anon, authenticated using (false) with check (false);
revoke all on public.family_daily_poem_cache from public, anon, authenticated;