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

async function sha256Hex(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, "0")).join("");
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
    let email = String(body?.email ?? "").trim().toLowerCase();
    const username = String(body?.username ?? "").trim().toLowerCase();
    const legacyUsername = String(body?.legacy_username ?? "").trim().toLowerCase();
    const password = String(body?.password ?? "");
    const displayName = String(body?.display_name ?? "").trim();

    if (username) {
      if (!/^[a-z0-9._-]{3,32}$/.test(username)) {
        return reply({ error: "Логин: 3–32 символа, латинские буквы, цифры, точка, дефис или подчёркивание" }, 400);
      }
      if (email) return reply({ error: "Укажите либо логин семьи, либо электронную почту" }, 400);
      email = `user_${username}@accounts.familytracker.invalid`;
    } else if (!/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(email) || email.length > 254) {
      return reply({ error: "Введите действующий адрес электронной почты" }, 400);
    }
    if (password.length < 8 || password.length > 128) {
      return reply({ error: "Пароль должен содержать от 8 до 128 символов" }, 400);
    }

    const admin = createClient(url, secretKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });

    if (!["register", "login", "migrate"].includes(String(action))) {
      return reply({ error: "Неизвестное действие" }, 400);
    }
    const clientIp = (
      req.headers.get("cf-connecting-ip") ??
      req.headers.get("x-real-ip") ??
      req.headers.get("x-forwarded-for")?.split(",")[0] ??
      ""
    ).trim();
    if (!clientIp || clientIp.length > 128) {
      return reply({ error: "Не удалось безопасно определить источник запроса" }, 503);
    }
    const ratePolicy = action === "register"
      ? { ipLimit: 5, identityLimit: 2, windowSeconds: 3600 }
      : action === "migrate"
      ? { ipLimit: 8, identityLimit: 3, windowSeconds: 3600 }
      : { ipLimit: 20, identityLimit: 8, windowSeconds: 900 };
    const identity = action === "migrate"
      ? `legacy:${legacyUsername}`
      : username ? `username:${username}` : `email:${email}`;
    const ipBucket = await sha256Hex(`family-auth:${action}:ip:${clientIp}`);
    const identityBucket = await sha256Hex(`family-auth:${action}:identity:${identity}`);
    const [ipLimitResult, identityLimitResult] = await Promise.all([
      admin.rpc("consume_family_auth_rate_limit", {
        p_bucket_key: ipBucket,
        p_action: action,
        p_limit: ratePolicy.ipLimit,
        p_window_seconds: ratePolicy.windowSeconds,
      }),
      admin.rpc("consume_family_auth_rate_limit", {
        p_bucket_key: identityBucket,
        p_action: action,
        p_limit: ratePolicy.identityLimit,
        p_window_seconds: ratePolicy.windowSeconds,
      }),
    ]);
    if (ipLimitResult.error || identityLimitResult.error) {
      console.error("Family auth rate limiter unavailable");
      return reply({ error: "Защита авторизации временно недоступна. Повторите позже." }, 503);
    }
    if (ipLimitResult.data !== true || identityLimitResult.data !== true) {
      return reply({
        error: "Слишком много попыток. Подождите и повторите позже.",
        retry_after_seconds: ratePolicy.windowSeconds,
      }, 429);
    }

    let expectedAuthUserId: string | null = null;

    if (action === "register" && username) {
      if (displayName.length < 1 || displayName.length > 80) {
        return reply({ error: "Введите имя от 1 до 80 символов" }, 400);
      }
      const { data: existing, error: lookupError } = await admin
        .from("customer_usernames")
        .select("auth_user_id")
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
        email,
        password,
        email_confirm: true,
        user_metadata: { display_name: displayName },
      });
      if (createError || !created.user) {
        return reply({ error: createError?.message ?? "Не удалось создать учётную запись" }, 400);
      }
      expectedAuthUserId = created.user.id;
      const { error: mapError } = await admin.from("customer_usernames")
        .insert({ username, auth_user_id: created.user.id });
      if (mapError) {
        await admin.auth.admin.deleteUser(created.user.id);
        return reply({ error: mapError.code === "23505" ? "Этот логин уже занят" : "Не удалось сохранить семейный логин" }, 409);
      }
    } else if (action === "register") {
      const { data: existing, error: lookupError } = await admin
        .from("customer_usernames")
        .select("auth_user_id")
        .eq("email", email)
        .maybeSingle();
      if (lookupError) return reply({ error: "Не удалось проверить адрес. Повторите попытку." }, 503);
      if (existing) return reply({ error: "Эта почта уже привязана к семье" }, 409);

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
        email,
        password,
        email_confirm: true,
        user_metadata: {},
      });
      if (createError || !created.user) {
        return reply({ error: createError?.message ?? "Не удалось создать учётную запись" }, 400);
      }

      expectedAuthUserId = created.user.id;
      const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(email));
      const accountKey = "e_" + Array.from(new Uint8Array(digest)).slice(0, 15)
        .map((byte) => byte.toString(16).padStart(2, "0")).join("");
      const { error: mapError } = await admin.from("customer_usernames")
        .insert({ username: accountKey, email, auth_user_id: created.user.id });
      if (mapError) {
        await admin.auth.admin.deleteUser(created.user.id);
        return reply({ error: mapError.code === "23505" ? "Эта почта уже используется" : "Не удалось сохранить семейную учётную запись" }, 409);
      }
    } else if (action === "login" && username) {
      const { data: account, error: lookupError } = await admin
        .from("customer_usernames")
        .select("auth_user_id")
        .eq("username", username)
        .maybeSingle();
      if (lookupError) return reply({ error: "Не удалось проверить логин. Повторите попытку." }, 503);
      if (!account) return reply({ error: "Неверный логин или пароль" }, 401);
      expectedAuthUserId = account.auth_user_id;
    } else if (action === "login") {
      const { data: account, error: lookupError } = await admin
        .from("customer_usernames")
        .select("auth_user_id")
        .eq("email", email)
        .maybeSingle();
      if (lookupError) return reply({ error: "Не удалось проверить адрес. Повторите попытку." }, 503);
      if (!account) return reply({ error: "Неверная почта или пароль" }, 401);
      expectedAuthUserId = account.auth_user_id;
    } else if (action === "migrate") {
      if (!/^[a-z0-9._-]{3,32}$/.test(legacyUsername)) {
        return reply({ error: "Введите прежний логин семьи" }, 400);
      }
      if (displayName.length < 1 || displayName.length > 80) {
        return reply({ error: "Введите имя для этого устройства" }, 400);
      }
      const { data: account, error: lookupError } = await admin
        .from("customer_usernames")
        .select("auth_user_id, email")
        .eq("username", legacyUsername)
        .maybeSingle();
      if (lookupError) return reply({ error: "Не удалось найти прежнюю семью" }, 503);
      if (!account) return reply({ error: "Прежняя семья не найдена" }, 404);
      expectedAuthUserId = account.auth_user_id;
      if (account.email && account.email !== email) {
        return reply({ error: "Для этой семьи уже задан другой адрес" }, 409);
      }
      const oldIdentity = `user_${legacyUsername}@accounts.familytracker.invalid`;
      const { error: oldSignError } = await admin.auth.signInWithPassword({
        email: oldIdentity,
        password,
      });
      if (oldSignError) return reply({ error: "Прежний логин или пароль указан неверно" }, 401);
      const { error: updateError } = await admin.auth.admin.updateUserById(account.auth_user_id, {
        email,
        email_confirm: true,
      });
      if (updateError) return reply({ error: updateError.message }, 409);
      const { error: mapError } = await admin.from("customer_usernames")
        .update({ email })
        .eq("username", legacyUsername);
      if (mapError) return reply({ error: "Почта обновлена, но запись семьи не обновилась. Обратитесь в поддержку." }, 503);
    } else {
      return reply({ error: "Неизвестное действие" }, 400);
    }

    const { data: signed, error: signError } = await admin.auth.signInWithPassword({ email, password });
    if (signError || !signed.session || !signed.user ||
        (expectedAuthUserId !== null && signed.user.id !== expectedAuthUserId)) {
      return reply({ error: action === "register"
        ? "Семейная учётная запись создана, но вход не выполнен. Попробуйте войти."
        : "Неверная почта или пароль" }, 401);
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
