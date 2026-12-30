import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const languageNames: Record<string, string> = {
  ru: "Russian", en: "English", uk: "Ukrainian", de: "German", fr: "French",
  es: "Spanish", it: "Italian", pt: "Portuguese", pl: "Polish", tr: "Turkish",
  ar: "Arabic", "zh-CN": "Chinese (Simplified)", ja: "Japanese", ko: "Korean",
  hi: "Hindi", id: "Indonesian", vi: "Vietnamese", th: "Thai",
  nl: "Dutch", ro: "Romanian",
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
    return json({ error: "Сервис ежедневных стихотворений ещё не настроен." }, 503);
  }

  try {
    const authClient = createClient(supabaseUrl, anonKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });
    const { data: { user }, error: authError } = await authClient.auth.getUser(token);
    if (authError || !user) return json({ error: "Сеанс истёк. Войдите заново." }, 401);

    const body = await req.json().catch(() => null);
    const poemNumber = Number(body?.poem_number);
    const targetLanguage = typeof body?.language === "string" ? body.language : "ru";
    const responseLanguage = languageNames[targetLanguage];
    if (!Number.isInteger(poemNumber) || poemNumber < 1 || poemNumber > 178) {
      return json({ error: "Номер рубаи должен быть от 1 до 178." }, 400);
    }
    if (!responseLanguage) return json({ error: "Язык стихотворения не поддерживается." }, 400);

    const secretKeysRaw = Deno.env.get("SUPABASE_SECRET_KEYS");
    let serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    if (!serviceKey && secretKeysRaw) {
      try { serviceKey = JSON.parse(secretKeysRaw)["default"]; } catch { /* invalid fallback secret */ }
    }
    if (!serviceKey) return json({ error: "Серверный кэш стихотворений не настроен." }, 503);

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
    const { data: storedKey, error: storedKeyError } = await admin.rpc("get_family_gemini_key", {
      p_family_id: familyId,
    });
    if (storedKeyError) {
      console.error("Family Gemini key lookup failed", storedKeyError.message);
      return json({ error: "Не удалось получить ключ этой семьи." }, 503);
    }
    let geminiKey = typeof storedKey === "string" ? storedKey : "";
    if (!geminiKey) {
      const legacyKey = (Deno.env.get("GEMINI_API_KEY") ?? "").trim();
      // Validate before the Vault RPC; invalid legacy secrets must not generate server errors.
      const legacyKeyIsValid = /^[A-Za-z0-9_-]{20,512}$/.test(legacyKey);
      const { count: familyCount, error: familyCountError } = await admin
        .from("families")
        .select("id", { count: "exact", head: true });
      if (familyCountError) {
        console.error("Family count lookup failed", familyCountError.message);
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
        geminiKey = legacyKey;
      } else {
        return json({ error: "Для этой семьи не настроен отдельный ключ Gemini." }, 409);
      }
    }
    const { data: cached, error: cacheError } = await admin
      .from("family_daily_poem_cache")
      .select("poem_number,persian_text,russian_translation,source_url,translations")
      .eq("poem_number", poemNumber)
      .maybeSingle();
    if (cacheError) console.error("Daily poem cache read failed", cacheError.message);

    const translations = (cached?.translations && typeof cached.translations === "object")
      ? cached.translations as Record<string, string>
      : {};
    const cachedTranslation = translations[targetLanguage] ||
      (targetLanguage === "ru" ? cached?.russian_translation : null);
    if (cached && typeof cachedTranslation === "string" && cachedTranslation.trim()) {
      return json({
        poem_number: poemNumber,
        persian_text: cached.persian_text,
        russian_translation: cached.russian_translation,
        translation: cachedTranslation,
        target_language: targetLanguage,
        source_url: cached.source_url,
      });
    }

    const { data: allowed, error: quotaError } = await admin.rpc("consume_family_api_quota", {
      p_user_id: user.id,
      p_action: "daily_poem",
      p_limit: 50,
      p_window: "day",
    });
    if (quotaError) {
      console.error("API quota check failed", quotaError.message);
      return json({ error: "Не удалось проверить лимит запросов." }, 503);
    }
    if (allowed !== true) return json({ error: "Достигнут лимит запросов. Попробуйте позже." }, 429);

    const sourceUrl = cached?.source_url ??
      `https://raw.githubusercontent.com/ganjoor/ganjoor-data/main/poets/khayyam/robaee/sh${poemNumber}.json`;
    let persianText = typeof cached?.persian_text === "string" ? cached.persian_text : "";
    if (!persianText) {
      const sourceResponse = await fetch(sourceUrl, { signal: AbortSignal.timeout(15000) });
      if (!sourceResponse.ok) return json({ error: "Не удалось получить персидский текст рубаи." }, 502);
      const source = await sourceResponse.json();
      persianText = source?.Sections?.[0]?.PlainText;
      if (typeof persianText !== "string" || !persianText.trim()) {
        return json({ error: "В источнике отсутствует текст этого рубаи." }, 502);
      }
    }

    const upstream = await fetch(
      "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent",
      {
        method: "POST",
        headers: { "Content-Type": "application/json", "x-goog-api-key": geminiKey },
        body: JSON.stringify({
          systemInstruction: {
            parts: [{
              text: `Ты литературный переводчик с классического персидского языка. Переведи данное рубаи на естественный ${responseLanguage}. Сохрани смысл, образы и философский тон, не добавляй собственных мыслей. Верни ровно четыре стихотворные строки, без заголовка и пояснений. Не выдумывай имя переводчика.`
            }]
          },
          contents: [{ role: "user", parts: [{ text: persianText }] }],
          generationConfig: { temperature: 0.2, maxOutputTokens: 400 }
        }),
        signal: AbortSignal.timeout(30000),
      }
    );
    const result = await upstream.json().catch(() => ({}));
    if (!upstream.ok) {
      console.error("Daily poem Gemini error", upstream.status);
      return json(
        { error: upstream.status === 429 ? "Лимит запросов Gemini. Попробуйте позже." : "Не удалось перевести рубаи." },
        upstream.status === 429 ? 429 : 502
      );
    }
    const translation = result?.candidates?.[0]?.content?.parts
      ?.map((part: { text?: string }) => part.text ?? "")
      .join("")
      .trim();
    if (!translation) return json({ error: "Перевод рубаи не получен." }, 502);

    const updatedTranslations = { ...translations, [targetLanguage]: translation };
    const russianTranslation = targetLanguage === "ru"
      ? translation
      : (cached?.russian_translation ?? "");
    const record = {
      poem_number: poemNumber,
      persian_text: persianText,
      russian_translation: russianTranslation,
      source_url: sourceUrl,
      translations: updatedTranslations,
    };
    const { error: writeError } = await admin.from("family_daily_poem_cache").upsert(record);
    if (writeError) console.error("Daily poem cache write failed", writeError.message);

    return json({
      ...record,
      translation,
      target_language: targetLanguage,
    });
  } catch (error) {
    console.error("family-daily-poem failed", error);
    return json({ error: "Не удалось загрузить стихотворение. Проверьте интернет." }, 502);
  }
});
