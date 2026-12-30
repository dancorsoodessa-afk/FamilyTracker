
alter table public.customer_usernames
  add column if not exists email text;

create unique index if not exists customer_usernames_email_lower_uidx
  on public.customer_usernames (lower(email))
  where email is not null;
