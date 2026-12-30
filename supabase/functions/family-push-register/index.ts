import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}

function serviceKey(): string | null {
  const direct = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (direct) return direct;
  try {
    const parsed = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
    return typeof parsed.default === "string" ? parsed.default : null;
  } catch {
    return null;
  }
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Метод не поддерживается." }, 405);

  const authorization = req.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return json({ error: "Требуется вход в семейный аккаунт." }, 401);
  const url = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? Deno.env.get("SUPABASE_PUBLISHABLE_KEY");
  const adminKey = serviceKey();
  if (!url || !anonKey || !adminKey) return json({ error: "Сервер регистрации уведомлений не настроен." }, 503);

  try {
    const userClient = createClient(url, anonKey, {
      global: { headers: { Authorization: authorization } },
      auth: { autoRefreshToken: false, persistSession: false },
    });
    const { data: { user }, error: authError } = await userClient.auth.getUser();
    if (authError || !user) return json({ error: "Сеанс истёк. Войдите заново." }, 401);

    const body = await req.json().catch(() => null);
    const profileId = typeof body?.profile_id === "string" ? body.profile_id : "";
    const deviceKey = typeof body?.device_key === "string" ? body.device_key : "";
    const token = typeof body?.token === "string" ? body.token.trim() : "";
    const action = typeof body?.action === "string" ? body.action : "register";
    if (!profileId || deviceKey.length < 32 || !["register", "unregister"].includes(action)) {
      return json({ error: "Некорректные данные устройства." }, 400);
    }
    if (action === "register" && (token.length < 80 || token.length > 4096 || [...token].some((character) => character.trim() === ""))) {
      return json({ error: "Токен уведомлений имеет неверный формат." }, 400);
    }

    const { data: members, error: memberError } = await userClient.rpc("device_list_members", {
      p_profile_id: profileId,
      p_device_key: deviceKey,
    });
    if (memberError || !Array.isArray(members) || !members.some((row: { profile_id?: string }) => row.profile_id === profileId)) {
      return json({ error: "Профиль устройства не подтверждён." }, 403);
    }

    const admin = createClient(url, adminKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });
    const { data: membership, error: membershipError } = await admin
      .from("device_family_members")
      .select("family_id")
      .eq("profile_id", profileId)
      .maybeSingle();
    if (membershipError || !membership?.family_id) {
      return json({ error: "Устройство ещё не состоит в семейной группе." }, 409);
    }

    if (action === "unregister") {
      const { error } = await admin.from("device_push_tokens")
        .delete().eq("profile_id", profileId).eq("auth_user_id", user.id);
      if (error) return json({ error: "Не удалось отключить уведомления." }, 503);
      return json({ registered: false });
    }

    const { error: upsertError } = await admin.from("device_push_tokens").upsert({
      auth_user_id: user.id,
      family_id: membership.family_id,
      profile_id: profileId,
      token,
      platform: "android",
      updated_at: new Date().toISOString(),
    }, { onConflict: "token" });
    if (upsertError) {
      console.error("FCM token registration failed", upsertError.message);
      return json({ error: "Не удалось зарегистрировать устройство для уведомлений." }, 503);
    }
    return json({ registered: true });
  } catch (error) {
    console.error("family-push-register failed", error);
    return json({ error: "Не удалось зарегистрировать уведомления." }, 500);
  }
});
