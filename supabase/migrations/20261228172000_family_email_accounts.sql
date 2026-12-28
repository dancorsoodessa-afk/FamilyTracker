-- One real email address identifies each shared family account.
-- Keep the legacy username mapping so existing families can migrate without losing data.
alter table public.customer_usernames
  add column if not exists email text;

create unique index if not exists customer_usernames_email_lower_uidx
  on public.customer_usernames (lower(email))
  where email is not null;

comment on column public.customer_usernames.email is
  'Canonical shared family email. Legacy username remains only for one-time account migration.';
