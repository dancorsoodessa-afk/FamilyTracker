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
  const geminiKey = Deno.env.get("GEMINI_API_KEY");
  if (!supabaseUrl || !anonKey || !geminiKey) {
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
    const prompt = typeof body?.prompt === "string" ? body.prompt.trim() : "";
    if (!prompt || prompt.length > 4000) {
      return json({ error: "Сообщение должно содержать от 1 до 4000 символов." }, 400);
    }

    const upstream = await fetch(
      "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
      {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": geminiKey,
        },
        body: JSON.stringify({
          systemInstruction: {
            parts: [{
              text: "Ты семейный помощник приложения «Моя семья». Отвечай по-русски, спокойно, ясно и кратко. Не утверждай, что выполнил действия на телефоне или получил доступ к геолокации, чатам, контактам или файлам, если эти данные явно не переданы в запросе. Не проси пароли, коды входа или секреты. Для действий, влияющих на безопасность, деньги, сообщения или настройки, сначала объясни действие и попроси явное подтверждение."
            }]
          },
          contents: [{ role: "user", parts: [{ text: prompt }] }],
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
