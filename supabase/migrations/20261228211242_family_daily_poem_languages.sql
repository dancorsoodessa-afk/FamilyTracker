alter table public.family_daily_poem_cache
  add column if not exists translations jsonb not null default '{}'::jsonb;

comment on column public.family_daily_poem_cache.translations
  is 'Cached translations keyed by supported interface language code; server-only access.';
