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
  if (!supabaseUrl || !anonKey) return json({ error: "Сервер маршрутов не настроен." }, 503);

  try {
    const authClient = createClient(supabaseUrl, anonKey, { auth: { autoRefreshToken: false, persistSession: false } });
    const { data: { user }, error } = await authClient.auth.getUser(token);
    if (error || !user) return json({ error: "Сеанс истёк. Войдите заново." }, 401);

    const body = await req.json().catch(() => null);
    const originLat = Number(body?.origin_lat);
    const originLon = Number(body?.origin_lon);
    const destinationLat = Number(body?.destination_lat);
    const destinationLon = Number(body?.destination_lon);
    const mode = typeof body?.mode === "string" ? body.mode : "auto";
    const costing = new Set(["auto", "pedestrian", "bicycle"]);
    const validCoordinate = (lat: number, lon: number) =>
      Number.isFinite(lat) && Number.isFinite(lon) && lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180;
    if (!validCoordinate(originLat, originLon) || !validCoordinate(destinationLat, destinationLon)) {
      return json({ error: "Координаты начала или назначения указаны неверно." }, 400);
    }
    if (!costing.has(mode)) return json({ error: "Этот способ передвижения не поддерживается." }, 400);
    const response = await fetch("https://valhalla1.openstreetmap.de/route", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "Accept": "application/json",
        "X-Client-Id": "familytracker-android",
      },
      body: JSON.stringify({
        locations: [
          { lat: originLat, lon: originLon },
          { lat: destinationLat, lon: destinationLon },
        ],
        costing: mode,
        units: "kilometers",
        language: "ru-RU",
        format: "osrm",
        shape_format: "geojson",
        directions_type: "instructions",
        alternates: 0,
      }),
      signal: AbortSignal.timeout(25000),
    });
    const route = await response.json().catch(() => ({}));
    if (!response.ok || route?.trip?.status !== 0) {
      console.error("Valhalla route error", response.status, route?.trip?.status_message);
      return json({ error: "Маршрут сейчас недоступен. Попробуйте ещё раз." }, response.status === 429 ? 429 : 502);
    }
    const trip = route.trip;
    const legs = Array.isArray(trip.legs) ? trip.legs : [];
    return json({
      summary: trip.summary,
      geometry: legs.map((leg: any) => leg.shape),
      maneuvers: legs.flatMap((leg: any) => leg.steps ?? []),
      units: trip.units ?? "kilometers",
      language: trip.language ?? "ru-RU",
      source: "OpenStreetMap / Valhalla",
    });
  } catch (error) {
    console.error("family-route failed", error);
    return json({ error: "Не удалось построить маршрут. Проверьте интернет." }, 502);
  }
});
