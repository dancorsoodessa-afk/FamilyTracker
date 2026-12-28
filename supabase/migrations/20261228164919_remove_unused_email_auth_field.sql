drop index if exists public.customer_usernames_email_lower_uidx;
alter table public.customer_usernames drop column if exists email;
