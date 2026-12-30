Deno.serve((req: Request) => {
  if (req.method !== "GET" && req.method !== "HEAD") {
    return new Response("Метод не поддерживается.", { status: 405 });
  }

  const url = new URL(req.url);
  const code = (url.searchParams.get("code") ?? "").trim().toUpperCase();
  if (!/^[A-F0-9]{12}$/.test(code)) {
    return new Response("Ссылка приглашения недействительна или повреждена.", {
      status: 400,
      headers: { "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" },
    });
  }

  const intentUrl = `intent://join?code=${encodeURIComponent(code)}#Intent;scheme=familytracker;package=ru.moyasemya.familytracker;end`;
  const headers = {
    "Content-Type": "text/html; charset=utf-8",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "no-referrer",
    "Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'",
  };

  if (req.method === "HEAD") return new Response(null, { status: 200, headers });

  const html = `<!doctype html>
<html lang="ru">
<head>
  <meta charset="UTF-8">
  <meta http-equiv="Content-Type" content="text/html; charset=UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>Приглашение в семью — Моя семья</title>
  <style>
    body{font:16px system-ui,sans-serif;background:#f7f5ef;color:#26352f;margin:0;padding:32px 20px}
    main{max-width:420px;margin:8vh auto;background:#fff;padding:28px;border-radius:20px}
    a{display:block;text-align:center;background:#315e50;color:#fff;padding:15px;border-radius:12px;text-decoration:none;font-weight:700}
    code{font-size:1.25rem;letter-spacing:.12em}
  </style>
</head>
<body>
  <main>
    <h1>Вас пригласили в семью</h1>
    <p>Откройте приглашение в приложении «Моя семья».</p>
    <a href="${intentUrl}">Открыть приложение</a>
    <p><a href="familytracker://join?code=${encodeURIComponent(code)}">Открыть приложение напрямую</a></p>
    <p>Если приложение не открылось, запустите его и введите код вручную:</p>
    <p><code>${code}</code></p>
  </main>
</body>
</html>`;

  return new Response(new TextEncoder().encode(html), { status: 200, headers });
});
