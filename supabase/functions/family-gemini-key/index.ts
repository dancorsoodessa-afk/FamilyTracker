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

function getServiceKey(): string | null {
  const direct = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (direct) return direct;
  const raw = Deno.env.get("SUPABASE_SECRET_KEYS");
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw);
    return typeof parsed.default === "string" ? parsed.default : null;
  } catch {
    return null;
  }
}

async function verifyGeminiKey(apiKey: string): Promise<boolean> {
  const response = await fetch(
    "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
    {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
      body: JSON.stringify({
        contents: [{ role: "user", parts: [{ text: "Reply with exactly: OK" }] }],
        generationConfig: { temperature: 0, maxOutputTokens: 8 },
      }),
      signal: AbortSignal.timeout(20000),
    },
  );
  return response.ok;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Метод не поддерживается." }, 405);

  const authorization = req.headers.get("Authorization") ?? "";
  const token = authorization.startsWith("Bearer ") ? authorization.slice(7) : "";
  if (!token) return json({ error: "Требуется вход в семейный аккаунт." }, 401);

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? Deno.env.get("SUPABASE_PUBLISHABLE_KEY");
  const serviceKey = getServiceKey();
  if (!supabaseUrl || !anonKey || !serviceKey) return json({ error: "Серверная настройка неполная." }, 503);

  try {
    const authClient = createClient(supabaseUrl, anonKey, {
      global: { headers: { Authorization: `Bearer ${token}` } },
      auth: { autoRefreshToken: false, persistSession: false },
    });
    const { data: { user }, error: authError } = await authClient.auth.getUser();
    if (authError || !user) return json({ error: "Сеанс истёк. Войдите заново." }, 401);

    const admin = createClient(supabaseUrl, serviceKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });
    const body = await req.json().catch(() => null);
    const action = typeof body?.action === "string" ? body.action : "status";
    const profileId = typeof body?.profile_id === "string" ? body.profile_id : "";
    const deviceKey = typeof body?.device_key === "string" ? body.device_key : "";
    if (!profileId || deviceKey.length < 32) {
      return json({ error: "Профиль этого устройства не подтверждён." }, 400);
    }
    const { data: deviceMembers, error: deviceMembersError } = await authClient.rpc(
      "device_list_members",
      { p_profile_id: profileId, p_device_key: deviceKey },
    );
    if (deviceMembersError || !Array.isArray(deviceMembers) ||
        !deviceMembers.some((member: { profile_id?: string }) => member.profile_id === profileId)) {
      return json({ error: "Устройство не состоит в этой семейной группе." }, 403);
    }
    const { data: deviceMembership, error: deviceMembershipError } = await admin
      .from("device_family_members")
      .select("family_id,role")
      .eq("profile_id", profileId)
      .maybeSingle();
    if (deviceMembershipError || !deviceMembership?.family_id) {
      return json({ error: "Не удалось определить роль устройства в семье." }, 403);
    }
    const familyId = deviceMembership.family_id as string;
    const canManage = deviceMembership.role === "owner";

    if (action === "status") {
      const { data: existing, error } = await admin.rpc("get_family_gemini_key", {
        p_family_id: familyId,
      });
      if (error) {
        console.error("Gemini key status lookup failed", error.message);
        return json({ error: "Не удалось проверить настройки Gemini." }, 503);
      }
      if (typeof existing === "string" && existing.length > 0) {
        return json({ configured: true, canManage, source: "vault" });
      }
      const legacyKey = (Deno.env.get("GEMINI_API_KEY") ?? "").trim();
      // Validate before the Vault RPC; invalid legacy secrets must not generate server errors.
      const legacyKeyIsValid = /^[A-Za-z0-9_-]{20,512}$/.test(legacyKey);
      const { count: familyCount, error: countError } = await admin
        .from("families")
        .select("id", { count: "exact", head: true });
      if (countError) {
        console.error("Family count lookup failed", countError.message);
        return json({ error: "Не удалось определить семейную группу." }, 503);
      }
      if (familyCount === 1 && legacyKeyIsValid) {
        const { error: seedError } = await admin.rpc("upsert_family_gemini_key", {
          p_family_id: familyId,
          p_api_key: legacyKey,
        });
        if (seedError) {
          console.error("Legacy Gemini key migration failed", seedError.message);
          return json({ error: "Не удалось перенести ключ в защищённое хранилище семьи." }, 503);
        }
        return json({ configured: true, canManage, source: "vault_migrated" });
      }
      return json({ configured: false, canManage });
    }

    if (!canManage) {
      return json({ error: "Только администратор семьи может менять ключ Gemini." }, 403);
    }

    if (action === "set") {
      const apiKey = typeof body?.api_key === "string" ? body.api_key.trim() : "";
      if (apiKey.length < 20 || apiKey.length > 512 || [...apiKey].some((character) => character.charCodeAt(0) <= 32 || character.charCodeAt(0) === 127)) {
        return json({ error: "Ключ Gemini имеет неверный формат." }, 400);
      }
      const valid = await verifyGeminiKey(apiKey);
      if (!valid) return json({ error: "Google Gemini отклонил ключ. Проверьте его в Google AI Studio." }, 400);
      const { error } = await admin.rpc("upsert_family_gemini_key", {
        p_family_id: familyId,
        p_api_key: apiKey,
      });
      if (error) {
        console.error("Gemini key Vault write failed", error.message);
        return json({ error: "Не удалось безопасно сохранить ключ семьи." }, 503);
      }
      return json({ configured: true, verified: true });
    }

    if (action === "test") {
      const { data: apiKey, error } = await admin.rpc("get_family_gemini_key", {
        p_family_id: familyId,
      });
      if (error || typeof apiKey !== "string" || !apiKey) {
        return json({ error: "Для этой семьи ещё не сохранён собственный ключ Gemini." }, 409);
      }
      const valid = await verifyGeminiKey(apiKey);
      return valid
        ? json({ configured: true, verified: true })
        : json({ configured: true, verified: false, error: "Google Gemini не принял сохранённый ключ." }, 502);
    }

    return json({ error: "Неизвестное действие." }, 400);
  } catch (error) {
    console.error("family-gemini-key failed", error);
    return json({ error: "Не удалось выполнить операцию с ключом Gemini." }, 500);
  }
});
