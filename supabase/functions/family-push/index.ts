import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function reply(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...cors, "Content-Type": "application/json; charset=utf-8" },
  });
}

function base64Url(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}

function pemBytes(pem: string): Uint8Array {
  const base64 = pem.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "");
  const binary = atob(base64);
  return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}

async function firebaseAccessToken(account: {
  client_email: string;
  private_key: string;
}): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const header = base64Url(new TextEncoder().encode(JSON.stringify({ alg: "RS256", typ: "JWT" })));
  const claims = base64Url(new TextEncoder().encode(JSON.stringify({
    iss: account.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  })));
  const unsigned = header + "." + claims;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemBytes(account.private_key.replace(/\\n/g, "\n")),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = new Uint8Array(await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(unsigned),
  ));
  const assertion = unsigned + "." + base64Url(signature);
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  if (!response.ok) throw new Error("Firebase OAuth token request failed");
  const data = await response.json();
  if (typeof data.access_token !== "string") throw new Error("Firebase OAuth response has no access token");
  return data.access_token;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return reply({ error: "Метод не поддерживается" }, 405);

  try {
    const url = Deno.env.get("SUPABASE_URL");
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? Deno.env.get("SUPABASE_PUBLISHABLE_KEY");
    const secretKeysRaw = Deno.env.get("SUPABASE_SECRET_KEYS");
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ??
      (secretKeysRaw ? JSON.parse(secretKeysRaw)["default"] : undefined);
    const authorization = req.headers.get("Authorization");
    if (!url || !anonKey || !serviceKey || !authorization?.startsWith("Bearer ")) {
      return reply({ error: "Сервер уведомлений не настроен" }, 503);
    }

    const body = await req.json();
    const type = String(body?.type ?? "");
    const profileId = String(body?.p_profile_id ?? "");
    const deviceKey = String(body?.p_device_key ?? "");
    if (!profileId || deviceKey.length < 32 || !["message", "sos", "health"].includes(type)) {
      return reply({ error: "Некорректные данные уведомления" }, 400);
    }

    const userClient = createClient(url, anonKey, {
      global: { headers: { Authorization: authorization } },
      auth: { autoRefreshToken: false, persistSession: false },
    });
    const { data: authData, error: authError } = await userClient.auth.getUser();
    if (authError || !authData.user) return reply({ error: "Требуется вход в семейный аккаунт" }, 401);

    const admin = createClient(url, serviceKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });

    if (type === "health") {
      const { data: members, error: membersError } = await userClient.rpc(
        "device_list_members",
        { p_profile_id: profileId, p_device_key: deviceKey },
      );
      if (membersError || !Array.isArray(members) ||
          !members.some((member: { profile_id?: string }) => member.profile_id === profileId)) {
        return reply({ error: "Профиль устройства не подтверждён" }, 403);
      }
      const [{ data: tokenRow, error: tokenError }] = await Promise.all([
        admin.from("device_push_tokens").select("id").eq("profile_id", profileId)
          .eq("auth_user_id", authData.user.id).limit(1).maybeSingle(),
      ]);
      if (tokenError) return reply({ error: "Не удалось проверить регистрацию устройства" }, 503);
      const accountRaw = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON");
      let serverConfigured = false;
      if (accountRaw) {
        try {
          const account = JSON.parse(accountRaw);
          serverConfigured = Boolean(account.project_id && account.client_email && account.private_key);
        } catch {
          serverConfigured = false;
        }
      }
      return reply({ serverConfigured, deviceRegistered: Boolean(tokenRow) });
    }

    let familyId = "";
    let recipientProfileIds: string[] = [];
    let title = "";
    let text = "";
    const data: Record<string, string> = { type };

    if (type === "message") {
      const conversationId = String(body?.conversation_id ?? "");
      const messageId = String(body?.message_id ?? "");
      if (!conversationId || !messageId) return reply({ error: "Не указан чат или сообщение" }, 400);

      const { data: members, error: membersError } = await userClient.rpc(
        "device_list_conversation_members",
        {
          p_profile_id: profileId,
          p_device_key: deviceKey,
          p_conversation_id: conversationId,
        },
      );
      if (membersError || !Array.isArray(members) ||
          !members.some((member: { profile_id?: string }) => member.profile_id === profileId)) {
        return reply({ error: "Нет доступа к этому чату" }, 403);
      }

      const [{ data: message, error: messageError }, { data: conversation, error: conversationError },
        { data: sender }] = await Promise.all([
        admin.from("device_messages").select("id,conversation_id,sender_profile_id,body")
          .eq("id", messageId).eq("conversation_id", conversationId)
          .eq("sender_profile_id", profileId).maybeSingle(),
        admin.from("conversations").select("family_id").eq("id", conversationId).maybeSingle(),
        admin.from("device_profiles").select("display_name").eq("id", profileId).maybeSingle(),
      ]);
      if (messageError || conversationError || !message || !conversation?.family_id) {
        return reply({ error: "Сообщение не найдено" }, 404);
      }
      familyId = String(conversation.family_id);
      recipientProfileIds = members.map((member: { profile_id?: string }) => String(member.profile_id ?? ""))
        .filter((id) => id && id !== profileId);
      title = String(sender?.display_name ?? "Новое сообщение").slice(0, 100);
      text = String(message.body ?? "").slice(0, 350);
      data.conversation_id = conversationId;
      data.message_id = messageId;
    } else {
      const alertId = String(body?.alert_id ?? "");
      if (!alertId) return reply({ error: "Не указан сигнал SOS" }, 400);

      const { data: members, error: membersError } = await userClient.rpc(
        "device_list_members",
        { p_profile_id: profileId, p_device_key: deviceKey },
      );
      if (membersError || !Array.isArray(members) ||
          !members.some((member: { profile_id?: string }) => member.profile_id === profileId)) {
        return reply({ error: "Нет доступа к семейным уведомлениям" }, 403);
      }

      const [{ data: alert, error: alertError }, { data: sender }] = await Promise.all([
        admin.from("device_sos_alerts")
          .select("id,family_id,profile_id,message,latitude,longitude")
          .eq("id", alertId).eq("profile_id", profileId).maybeSingle(),
        admin.from("device_profiles").select("display_name").eq("id", profileId).maybeSingle(),
      ]);
      if (alertError || !alert) return reply({ error: "Сигнал SOS не найден" }, 404);
      familyId = String(alert.family_id);
      recipientProfileIds = members.map((member: { profile_id?: string }) => String(member.profile_id ?? ""))
        .filter((id) => id && id !== profileId);
      title = "Сигнал SOS";
      text = (String(sender?.display_name ?? "Участник семьи") + ": " +
        String(alert.message ?? "Нужна помощь")).slice(0, 350);
      data.alert_id = alertId;
      if (alert.latitude !== null && alert.latitude !== undefined) data.latitude = String(alert.latitude);
      if (alert.longitude !== null && alert.longitude !== undefined) data.longitude = String(alert.longitude);
    }

    // Chat updates are intentionally in-app only. Keep push delivery for SOS.
    if (type === "message") return reply({ sent: 0, in_app_only: true });

    if (!familyId || recipientProfileIds.length === 0) {
      return reply({ sent: 0, failed: 0, no_recipients: true });
    }

    const { data: tokens, error: tokenError } = await admin.from("device_push_tokens")
      .select("token,profile_id")
      .eq("family_id", familyId)
      .in("profile_id", recipientProfileIds);
    if (tokenError) return reply({ error: "Не удалось получить адреса уведомлений" }, 503);
    if (!tokens?.length) return reply({ sent: 0, failed: 0, no_tokens: true });

    const accountRaw = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON");
    if (!accountRaw) return reply({ error: "Firebase ещё не подключён на сервере" }, 503);
    const account = JSON.parse(accountRaw);
    if (!account.project_id || !account.client_email || !account.private_key) {
      return reply({ error: "Серверные данные Firebase неполные" }, 503);
    }

    const accessToken = await firebaseAccessToken(account);
    const fcmUrl = `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(account.project_id)}/messages:send`;
    const payload = {
      title,
      body: text,
      ...data,
    };
    let sent = 0;
    let failed = 0;
    let removed = 0;
    let retryAttempts = 0;

    for (const row of tokens.slice(0, 500)) {
      let response: Response | null = null;
      for (let attempt = 0; attempt < 3; attempt += 1) {
        try {
          response = await fetch(fcmUrl, {
            method: "POST",
            headers: {
              Authorization: `Bearer ${accessToken}`,
              "Content-Type": "application/json",
            },
            body: JSON.stringify({
              message: {
                token: row.token,
                data: Object.fromEntries(Object.entries(payload).map(([key, value]) => [key, String(value)])),
                android: { priority: "HIGH", ttl: type === "sos" ? "2419200s" : "60s" },
              },
            }),
          });
          if (response.ok || (response.status !== 429 && response.status < 500)) break;
        } catch {
          response = null;
        }
        if (attempt < 2) {
          retryAttempts += 1;
          await new Promise((resolve) => setTimeout(resolve, 300 * (2 ** attempt)));
        }
      }

      if (response?.ok) {
        sent += 1;
      } else {
        failed += 1;
        const errorBody = await response?.json().catch(() => ({})) ?? {};
        const errorCode = String(errorBody?.error?.details?.[0]?.errorCode ?? "");
        if (response?.status === 404 || errorCode === "UNREGISTERED") {
          await admin.from("device_push_tokens").delete().eq("token", row.token);
          removed += 1;
        }
      }
    }

    return reply({ sent, failed, removed, retryAttempts, truncated: tokens.length > 500 });
  } catch (_error) {
    return reply({ error: "Не удалось отправить семейное уведомление" }, 500);
  }
});
