// LeXia's own door to Gemini (Cloudflare Pages Function, served at /ai on the files site).
// The key stays here, as the project's secret GEMINI_KEY (set by publish.yml); it is never in the APK.
// Only LeXia's own kind of question passes: one of two small models, JSON answers, a short body,
// a capped answer. Anything else is refused before Gemini is asked.
const MODELS = new Set(["gemini-3.1-flash-lite", "gemini-flash-lite-latest"]);
const MAX_BODY = 24 * 1024;

export async function onRequestPost({ request, env }) {
  const key = (env.GEMINI_KEY || "").trim();
  if (!key) return new Response("off", { status: 403 });
  const model = new URL(request.url).searchParams.get("model") || "";
  if (!MODELS.has(model)) return new Response("model", { status: 404 });
  const text = await request.text();
  if (text.length > MAX_BODY) return new Response("big", { status: 400 });
  let q;
  try {
    q = JSON.parse(text);
  } catch (e) {
    return new Response("json", { status: 400 });
  }
  const g = q.generationConfig || {};
  if (g.responseMimeType !== "application/json" || !g.responseSchema || !Array.isArray(q.contents)) {
    return new Response("shape", { status: 400 });
  }
  const body = JSON.stringify({
    systemInstruction: q.systemInstruction,
    contents: q.contents.slice(0, 1),
    generationConfig: { ...g, maxOutputTokens: Math.min(Number(g.maxOutputTokens) || 4096, 4096) },
  });
  const r = await fetch(
    `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`,
    { method: "POST", headers: { "Content-Type": "application/json", "x-goog-api-key": key }, body }
  );
  // Gemini's own code (429 out of quota, 404 model gone) goes back as it is; its error text does not.
  if (!r.ok) return new Response("gemini", { status: r.status });
  return new Response(await r.text(), {
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

export async function onRequest() {
  return new Response("POST only", { status: 405 });
}
