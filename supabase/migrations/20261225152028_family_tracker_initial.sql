-- FamilyTracker initial Supabase schema
-- Apply through Supabase SQL editor. Never expose service_role keys in Android.

create extension if not exists pgcrypto;

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  display_name text not null default '',
  avatar_url text,
  created_at timestamptz not null default now()
);
create table if not exists public.families (
  id uuid primary key default gen_random_uuid(),
  name text not null,
  created_by uuid not null references auth.users(id),
  created_at timestamptz not null default now()
);
create table if not exists public.family_members (
  family_id uuid not null references public.families(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null default 'member' check (role in ('owner','admin','member')),
  sharing_enabled boolean not null default false,
  joined_at timestamptz not null default now(),
  primary key (family_id, user_id)
);
create table if not exists public.location_updates (
  user_id uuid not null references auth.users(id) on delete cascade,
  family_id uuid not null references public.families(id) on delete cascade,
  latitude double precision not null check (latitude between -90 and 90),
  longitude double precision not null check (longitude between -180 and 180),
  accuracy_m real,
  battery_percent smallint check (battery_percent between 0 and 100),
  recorded_at timestamptz not null default now(),
  primary key (family_id, user_id)
);
create table if not exists public.family_invites (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  token_hash text not null unique,
  method text not null check (method in ('code','qr','phone')),
  phone_e164 text,
  expires_at timestamptz not null,
  used_at timestamptz,
  created_by uuid not null references auth.users(id),
  created_at timestamptz not null default now()
);
create table if not exists public.conversations (
  id uuid primary key default gen_random_uuid(),
  family_id uuid not null references public.families(id) on delete cascade,
  kind text not null check (kind in ('family','direct')),
  title text,
  created_at timestamptz not null default now()
);
create table if not exists public.conversation_members (
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  primary key (conversation_id, user_id)
);
create table if not exists public.messages (
  id uuid primary key default gen_random_uuid(),
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  sender_id uuid not null references auth.users(id),
  body text not null check (char_length(body) between 1 and 5000),
  created_at timestamptz not null default now(),
  edited_at timestamptz
);

create index if not exists idx_family_members_user on public.family_members(user_id);
create index if not exists idx_locations_family on public.location_updates(family_id);
create index if not exists idx_messages_conversation_time on public.messages(conversation_id, created_at desc);
create index if not exists idx_invites_family_expiry on public.family_invites(family_id, expires_at);

alter table public.profiles enable row level security;
alter table public.families enable row level security;
alter table public.family_members enable row level security;
alter table public.location_updates enable row level security;
alter table public.family_invites enable row level security;
alter table public.conversations enable row level security;
alter table public.conversation_members enable row level security;
alter table public.messages enable row level security;

-- SECURITY DEFINER helpers avoid recursive RLS when policies inspect membership tables.
create or replace function public.is_family_member(target_family uuid)
returns boolean language sql stable security definer set search_path = public
as $$ select exists (select 1 from public.family_members where family_id = target_family and user_id = auth.uid()); $$;
create or replace function public.shares_family_with(target_user uuid)
returns boolean language sql stable security definer set search_path = public
as $$ select exists (
  select 1 from public.family_members mine
  join public.family_members theirs on theirs.family_id = mine.family_id
  where mine.user_id = auth.uid() and theirs.user_id = target_user
); $$;
create or replace function public.is_conversation_member(target_conversation uuid)
returns boolean language sql stable security definer set search_path = public
as $$ select exists (select 1 from public.conversation_members where conversation_id = target_conversation and user_id = auth.uid()); $$;

create policy "profiles visible to shared family members"
on public.profiles for select to authenticated
using (id = auth.uid() or public.shares_family_with(id));
create policy "users update own profile"
on public.profiles for update to authenticated
using (id = auth.uid()) with check (id = auth.uid());
create policy "users create own profile"
on public.profiles for insert to authenticated with check (id = auth.uid());

create policy "family members can read their families"
on public.families for select to authenticated using (public.is_family_member(id));
create policy "authenticated users create families"
on public.families for insert to authenticated with check (created_by = auth.uid());

create policy "members can see family roster"
on public.family_members for select to authenticated using (public.is_family_member(family_id));
create policy "users update own sharing preference"
on public.family_members for update to authenticated
using (user_id = auth.uid()) with check (user_id = auth.uid());
revoke update on public.family_members from authenticated;
grant update (sharing_enabled) on public.family_members to authenticated;

create policy "family members read shared locations"
on public.location_updates for select to authenticated using (public.is_family_member(family_id));
create policy "users publish own location only when sharing enabled"
on public.location_updates for insert to authenticated
with check (
  user_id = auth.uid() and exists (
    select 1 from public.family_members m
    where m.family_id = location_updates.family_id and m.user_id = auth.uid() and m.sharing_enabled
  )
);
create policy "users update own location only when sharing enabled"
on public.location_updates for update to authenticated
using (user_id = auth.uid())
with check (
  user_id = auth.uid() and exists (
    select 1 from public.family_members m
    where m.family_id = location_updates.family_id and m.user_id = auth.uid() and m.sharing_enabled
  )
);

create policy "members see family conversations"
on public.conversations for select to authenticated using (public.is_family_member(family_id));
create policy "members see conversation roster"
on public.conversation_members for select to authenticated using (public.is_conversation_member(conversation_id));
create policy "conversation members read messages"
on public.messages for select to authenticated using (public.is_conversation_member(conversation_id));
create policy "conversation members send own messages"
on public.messages for insert to authenticated
with check (sender_id = auth.uid() and public.is_conversation_member(conversation_id));

-- Invites are accessible only through trusted Edge Functions.
revoke all on public.family_invites from anon, authenticated;
