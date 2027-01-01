// The player's page on our own server (plain http) and the TV widget call these functions from another address.
// They carry a token, never cookies, so naming the callers is enough.
// A packaged widget has no address: its page is "file://" or "null".
const PAGES = ["http://yairadio.duckdns.org:8088", "http://127.0.0.1:4187", "file://", "null"];

export function allowed(origin, env) {
  return PAGES.concat(String((env && env.PAGE_ORIGINS) || "").split(/[\s,]+/)).filter(Boolean).includes(origin);
}

export async function onRequest({ request, env, next }) {
  const origin = request.headers.get("Origin") || "";
  const ok = origin && allowed(origin, env);
  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: ok ? {
      "Access-Control-Allow-Origin": origin, "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
      "Access-Control-Allow-Headers": "Authorization, Content-Type, X-Ticket, X-YAi-Client, Range", "Access-Control-Max-Age": "86400", Vary: "Origin"
    } : {} });
  }
  const res = await next();
  if (!ok) return res;
  const out = new Response(res.body, res);
  out.headers.set("Access-Control-Allow-Origin", origin);
  out.headers.set("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges");
  out.headers.append("Vary", "Origin");
  return out;
}
