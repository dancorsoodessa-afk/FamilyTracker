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

async function isPwnedPassword(password: string): Promise<boolean> {
  const digest = await crypto.subtle.digest("SHA-1", new TextEncoder().encode(password));
  const hash = Array.from(new Uint8Array(digest), (byte) =>
    byte.toString(16).padStart(2, "0")
  ).join("").toUpperCase();
  const prefix = hash.slice(0, 5);
  const suffix = hash.slice(5);
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 5000);
  try {
    const response = await fetch(`https://api.pwnedpasswords.com/range/${prefix}`, {
      headers: {
        "Add-Padding": "true",
        "User-Agent": "FamilyTracker-Password-Protection",
      },
      signal: controller.signal,
    });
    if (!response.ok) throw new Error("Password reputation service unavailable");
    const rows = (await response.text()).split(/\r?\n/);
    return rows.some((row) => {
      const [candidate, count] = row.trim().split(":");
      return candidate?.toUpperCase() === suffix && Number(count) > 0;
    });
  } finally {
    clearTimeout(timeout);
  }
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return reply({ error: "Метод не поддерживается" }, 405);

  try {
    const url = Deno.env.get("SUPABASE_URL");
    const secretKeysRaw = Deno.env.get("SUPABASE_SECRET_KEYS");
    const secretKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ??
      (secretKeysRaw ? JSON.parse(secretKeysRaw)["default"] : undefined);
    if (!url || !secretKey) return reply({ error: "Сервер авторизации не настроен" }, 503);

    const body = await req.json();
    const action = body?.action;
    const username = String(body?.username ?? "").trim().toLowerCase();
    const password = String(body?.password ?? "");
    const displayName = String(body?.display_name ?? "").trim();

    // Пользовательский вход — только общий логин и пароль семьи.
    // Внутренний адрес нужен исключительно как идентификатор Supabase Auth.
    if (!/^[a-z0-9._-]{3,32}$/.test(username)) {
      return reply({ error: "Логин должен содержать 3–32 символа: латинские буквы, цифры, точку, дефис или подчёркивание" }, 400);
    }
    if (password.length < 8 || password.length > 128) {
      return reply({ error: "Пароль должен содержать от 8 до 128 символов" }, 400);
    }
    const authIdentity = `user_${username}@accounts.familytracker.invalid`;

    const admin = createClient(url, secretKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });

    if (action === "register") {
      if (displayName.length < 1 || displayName.length > 80) {
        return reply({ error: "Введите имя от 1 до 80 символов" }, 400);
      }
      const { data: existing, error: lookupError } = await admin
        .from("customer_usernames")
        .select("username")
        .eq("username", username)
        .maybeSingle();
      if (lookupError) return reply({ error: "Не удалось проверить логин. Повторите попытку." }, 503);
      if (existing) return reply({ error: "Этот логин уже занят" }, 409);

      let passwordIsPwned: boolean;
      try {
        passwordIsPwned = await isPwnedPassword(password);
      } catch {
        return reply({ error: "Не удалось проверить пароль. Повторите попытку позже." }, 503);
      }
      if (passwordIsPwned) {
        return reply({ error: "Этот пароль встречался в утечках. Выберите другой пароль." }, 400);
      }

      const { data: created, error: createError } = await admin.auth.admin.createUser({
        email: authIdentity,
        password,
        email_confirm: true,
        user_metadata: { display_name: displayName },
      });
      if (createError || !created.user) {
        return reply({ error: createError?.message ?? "Не удалось создать учётную запись" }, 400);
      }

      const { error: mapError } = await admin.from("customer_usernames")
        .insert({ username, auth_user_id: created.user.id });
      if (mapError) {
        await admin.auth.admin.deleteUser(created.user.id);
        return reply({ error: mapError.code === "23505" ? "Этот логин уже занят" : "Не удалось сохранить логин" }, 409);
      }
    } else if (action === "login") {
      const { data: account, error: lookupError } = await admin
        .from("customer_usernames")
        .select("auth_user_id")
        .eq("username", username)
        .maybeSingle();
      if (lookupError) return reply({ error: "Не удалось проверить логин. Повторите попытку." }, 503);
      if (!account) return reply({ error: "Неверный логин или пароль" }, 401);
    } else {
      return reply({ error: "Неизвестное действие" }, 400);
    }

    const { data: signed, error: signError } = await admin.auth.signInWithPassword({ email: authIdentity, password });
    if (signError || !signed.session || !signed.user) {
      return reply({ error: action === "register"
        ? "Учётная запись создана, но вход не выполнен. Попробуйте войти."
        : "Неверный логин или пароль" }, 401);
    }

    return reply({
      access_token: signed.session.access_token,
      refresh_token: signed.session.refresh_token,
      expires_in: signed.session.expires_in,
      token_type: signed.session.token_type,
      user: signed.user,
    });
  } catch (_error) {
    return reply({ error: "Не удалось выполнить запрос. Проверьте соединение и повторите." }, 500);
  }
});
