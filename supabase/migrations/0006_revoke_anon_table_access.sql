-- Explicitly remove the default anonymous table grants.
-- RLS remains enabled; signed-in access continues through authenticated grants.
revoke all on table
  public.profiles,
  public.families,
  public.family_members,
  public.location_updates,
  public.family_invites,
  public.conversations,
  public.conversation_members,
  public.messages,
  public.sos_alerts
from anon;
