import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json; charset=utf-8" },
  });
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Метод не поддерживается" }, 405);

  const authorization = req.headers.get("Authorization") ?? "";
  const token = authorization.startsWith("Bearer ") ? authorization.slice(7) : "";
  if (!token) return json({ error: "Требуется вход в семейный аккаунт" }, 401);

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? Deno.env.get("SUPABASE_PUBLISHABLE_KEY");
  if (!supabaseUrl || !anonKey) {
    return json({ error: "Сервер Gemini ещё не настроен. Добавьте GEMINI_API_KEY в секреты Supabase." }, 503);
  }

  try {
    const authClient = createClient(supabaseUrl, anonKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });
    const { data: { user }, error: authError } = await authClient.auth.getUser(token);
    if (authError || !user) {
      return json({ error: "Сеанс истёк. Войдите в семейный аккаунт заново." }, 401);
    }

    const body = await req.json().catch(() => null);
    const action = typeof body?.action === "string" ? body.action : "ask";
    const prompt = typeof body?.prompt === "string" ? body.prompt.trim() : "";
    const language = typeof body?.language === "string" ? body.language : "ru";
    const languageNames: Record<string, string> = {
      ru: "Russian", en: "English", uk: "Ukrainian", de: "German", fr: "French",
      es: "Spanish", it: "Italian", pt: "Portuguese", pl: "Polish", tr: "Turkish",
      ar: "Arabic", "zh-CN": "Chinese (Simplified)", ja: "Japanese", ko: "Korean",
      hi: "Hindi", id: "Indonesian", vi: "Vietnamese", th: "Thai",
      nl: "Dutch", ro: "Romanian",
    };

    const secretKeysRaw = Deno.env.get("SUPABASE_SECRET_KEYS");
    let serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!serviceKey && secretKeysRaw) {
      try { serviceKey = JSON.parse(secretKeysRaw)["default"]; } catch { /* invalid fallback secret */ }
    }
    if (!serviceKey) return json({ error: "Серверная проверка лимитов не настроена." }, 503);
    const admin = createClient(supabaseUrl, serviceKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });
    const { data: membership, error: membershipError } = await admin
      .from("family_members")
      .select("family_id")
      .eq("user_id", user.id)
      .maybeSingle();
    if (membershipError || !membership?.family_id) {
      return json({ error: "Учетная запись не связана с семейной группой." }, 403);
    }

    const familyId = membership.family_id as string;

    if (action === "configure_key") {
      const apiKey = typeof body?.api_key === "string" ? body.api_key.trim() : "";
      if (apiKey.length < 20 || apiKey.length > 512) {
        return json({ error: "Ключ Gemini должен содержать от 20 до 512 символов." }, 400);
      }
      const { data: family, error: familyError } = await admin
        .from("families")
        .select("created_by")
        .eq("id", familyId)
        .maybeSingle();
      if (familyError || !family) return json({ error: "Семейная группа не найдена." }, 404);
      if (family.created_by !== user.id) {
        return json({ error: "Настраивать ключ Gemini может только создатель семьи." }, 403);
      }
      const { error: saveError } = await admin.rpc("upsert_family_gemini_key", {
        p_family_id: familyId,
        p_api_key: apiKey,
      });
      if (saveError) {
        console.error("Family Gemini key save failed", saveError.message);
        return json({ error: "Не удалось сохранить ключ в защищённом хранилище семьи." }, 503);
      }
      return json({ configured: true });
    }

    if (action !== "ask" && action !== "status") {
      return json({ error: "Неизвестное действие Gemini." }, 400);
    }

    const { data: storedKey, error: storedKeyError } = await admin.rpc("get_family_gemini_key", {
      p_family_id: familyId,
    });
    if (storedKeyError) {
      console.error("Family Gemini key lookup failed", storedKeyError.message);
      return json({ error: "Не удалось получить ключ этой семьи." }, 503);
    }
    let geminiKey = typeof storedKey === "string" ? storedKey : "";
    const legacyKeyForStatus = Deno.env.get("GEMINI_API_KEY");
    if (action === "status") {
      const { count: familyCount, error: familyCountError } = await admin
        .from("families")
        .select("id", { count: "exact", head: true });
      if (familyCountError) return json({ error: "Не удалось проверить настройки Gemini." }, 503);
      return json({ configured: Boolean(geminiKey || (familyCount === 1 && legacyKeyForStatus)) });
    }
    if (!prompt || prompt.length > 4000) {
      return json({ error: "Сообщение должно содержать от 1 до 4000 символов." }, 400);
    }
    const attachment = body?.attachment && typeof body.attachment === "object" ? body.attachment : null;
    let attachmentPart: Record<string, unknown> | null = null;
    if (attachment) {
      const mime = typeof attachment.mime_type === "string" ? attachment.mime_type.toLowerCase() : "";
      const data = typeof attachment.data === "string" ? attachment.data : "";
      const allowedMime = /^(image\/(jpeg|png|webp|heic|heif)|application\/pdf|text\/plain|text\/csv|audio\/(mpeg|mp4|wav|webm)|video\/mp4)$/;
      if (!allowedMime.test(mime) || !data || data.length > 14_000_000 || !/^[A-Za-z0-9+/]+={0,2}$/.test(data)) {
        return json({ error: "Этот формат не поддерживается или вложение больше 10 МБ." }, 400);
      }
      attachmentPart = { inline_data: { mime_type: mime, data } };
    }
    const responseLanguage = languageNames[language];
    if (!responseLanguage) return json({ error: "Язык ответа не поддерживается." }, 400);
    if (!geminiKey) {
      const legacyKey = legacyKeyForStatus;
      const { count: familyCount, error: familyCountError } = await admin
        .from("families")
        .select("id", { count: "exact", head: true });
      if (familyCountError) {
        console.error("Family count lookup failed", familyCountError.message);
        return json({ error: "Не удалось определить семейную группу." }, 503);
      }
      // One-time compatibility migration for the existing single development family.
      // Once a second family exists, the project-level key is never shared with it.
      if (familyCount === 1 && legacyKey) {
        const { error: seedError } = await admin.rpc("upsert_family_gemini_key", {
          p_family_id: familyId,
          p_api_key: legacyKey,
        });
        if (seedError) {
          console.error("Legacy Gemini key migration failed", seedError.message);
          return json({ error: "Не удалось перенести ключ в защищённое хранилище семьи." }, 503);
        }
        geminiKey = legacyKey;
      } else {
        return json({ error: "Для этой семьи не настроен отдельный ключ Gemini." }, 409);
      }
    }

    const { data: allowed, error: quotaError } = await admin.rpc("consume_family_api_quota", {
      p_user_id: user.id,
      p_action: "gemini",
      p_limit: 30,
      p_window: "hour",
    });
    if (quotaError) {
      console.error("API quota check failed", quotaError.message);
      return json({ error: "Не удалось проверить лимит запросов." }, 503);
    }
    if (allowed !== true) return json({ error: "Достигнут лимит запросов. Попробуйте позже." }, 429);
    const historyContents: Array<{ role: "user" | "model"; parts: Array<{ text: string }> }> =
      (Array.isArray(body?.history) ? body.history : []).slice(-12).flatMap((turn: any) => {
        const role = turn?.role === "model" ? "model" : turn?.role === "user" ? "user" : null;
        const text = typeof turn?.text === "string" ? turn.text.trim().slice(0, 4000) : "";
        return role && text ? [{ role, parts: [{ text }] }] : [];
      });
    const upstream = await fetch(
      "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent",
      {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": geminiKey,
        },
        body: JSON.stringify({
          systemInstruction: {
            parts: [{
              text: `Ты семейный помощник приложения «Моя семья». Отвечай на языке ${responseLanguage}, спокойно, ясно и кратко. Если ниже передан блокнот этого пользователя, используй его как личный контекст: помни заметки и задачи в рамках доступного контекста, учитывай сроки и статусы, помогай находить записи и предупреждай о просроченных/ближайших задачах. Не выдумывай записи, даты или выполненные действия. Блокнот локальный, его содержимое передано пользователем для помощи; не раскрывай его без необходимости в ответе. Не утверждай, что выполнил действия на телефоне или получил доступ к геолокации, чатам, контактам или файлам, если эти данные явно не переданы в запросе. Не проси пароли, коды входа или секреты. Для действий, влияющих на безопасность, деньги, сообщения или настройки, сначала объясни действие и попроси явное подтверждение.${typeof body?.notebook_context === "string" && body.notebook_context.trim() ? "\\n\\nЛИЧНЫЙ БЛОКНОТ ПОЛЬЗОВАТЕЛЯ:\\n" + body.notebook_context.slice(0, 16000) : ""}`
            }]
          },
          contents: [...historyContents, {
            role: "user",
            parts: [
              { text: attachment ? `${prompt}\nПрикреплённый файл: ${String(attachment.name ?? "Вложение").slice(0, 160)}` : prompt },
              ...(attachmentPart ? [attachmentPart] : [])
            ]
          }],
          generationConfig: { temperature: 0.5, maxOutputTokens: 1200 }
        }),
        signal: AbortSignal.timeout(30000),
      }
    );

    const payload = await upstream.json().catch(() => ({}));
    if (!upstream.ok) {
      console.error("Gemini upstream error", upstream.status);
      return json({
        error: upstream.status === 429
          ? "Сейчас слишком много запросов. Попробуйте позже."
          : "Gemini временно недоступен. Попробуйте позже."
      }, upstream.status === 429 ? 429 : 502);
    }

    const answer = payload?.candidates?.[0]?.content?.parts
      ?.map((part: { text?: string }) => part.text ?? "")
      .join("")
      .trim();
    if (!answer) {
      return json({ error: "Gemini не вернул ответ. Попробуйте переформулировать вопрос." }, 502);
    }
    return json({ answer });
  } catch (error) {
    console.error("family-gemini request failed", error);
    return json({ error: "Не удалось связаться с Gemini. Проверьте интернет и повторите." }, 502);
  }
});
