Deno.serve((req: Request) => {
  const url = new URL(req.url);
  const code = (url.searchParams.get("code") ?? "").trim().toUpperCase();
  if (!/^[A-F0-9]{12}$/.test(code)) {
    return new Response("Ссылка приглашения недействительна или повреждена.", {
      status: 400,
      headers: { "Content-Type": "text/plain; charset=utf-8" },
    });
  }
  const deepLink = `familytracker://join?code=${encodeURIComponent(code)}`;
  return new Response(null, {
    status: 302,
    headers: { "Location": deepLink, "Cache-Control": "no-store" },
  });
});
