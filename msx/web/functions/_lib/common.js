// Shared helpers of the MSX server side (Cloudflare Pages Functions).
// The relay is never open: every request needs a ticket that only a signed-in account can get.
const enc = new TextEncoder();

export function json(data, status = 200, headers = {}) {
  return new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store", ...headers } });
}
export const fail = (status, code) => json({ error: { code } }, status);

export function b64u(bytes) {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
export function unb64u(text) {
  const bin = atob(String(text).replace(/-/g, "+").replace(/_/g, "/"));
  return Uint8Array.from(bin, (c) => c.charCodeAt(0));
}
export const b64uText = (t) => b64u(enc.encode(t));
export const textFromB64u = (t) => new TextDecoder().decode(unb64u(t));

async function hmacKey(env) {
  if (!env.TICKET_KEY || env.TICKET_KEY.length < 32) throw new Error("TICKET_KEY missing");
  return crypto.subtle.importKey("raw", enc.encode(env.TICKET_KEY), { name: "HMAC", hash: "SHA-256" }, false, ["sign", "verify"]);
}

export const TICKET_SECONDS = 12 * 3600;

export async function makeTicket(env, account) {
  const exp = Math.floor(Date.now() / 1000) + TICKET_SECONDS;
  const sub = b64u(new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode("msx|" + account))).slice(0, 9));
  const body = exp + "." + sub;
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", await hmacKey(env), enc.encode(body)));
  return { ticket: body + "." + b64u(sig), exp };
}

export async function readTicket(env, ticket) {
  const p = String(ticket || "").split(".");
  if (p.length !== 3 || !(Number(p[0]) > Date.now() / 1000)) return null;
  try {
    const ok = await crypto.subtle.verify("HMAC", await hmacKey(env), unb64u(p[2]), enc.encode(p[0] + "." + p[1]));
    return ok ? p[1] : null;
  } catch { return null; }
}

// Best effort per isolate: enough for one household, uncomfortable for abuse.
const hits = new Map();
export function tooFast(sub, max = 900) {
  const slot = Math.floor(Date.now() / 60000);
  const h = hits.get(sub);
  if (!h || h.slot !== slot) {
    if (hits.size > 5000) hits.clear();
    hits.set(sub, { slot, n: 1 });
    return false;
  }
  h.n++;
  return h.n > max;
}

/** Only public http(s) hosts; never this project itself. */
export function safeTarget(raw, self) {
  let u;
  try { u = new URL(raw); } catch { return null; }
  if (u.protocol !== "http:" && u.protocol !== "https:") return null;
  const h = u.hostname.toLowerCase().replace(/\.$/, "");
  if (!h || h === self || h === "localhost" || h.startsWith("[")) return null;
  if (/\.(localhost|local|internal|lan|home|arpa)$/.test(h) || !h.includes(".")) return null;
  const ip = /^(\d+)\.(\d+)\.(\d+)\.(\d+)$/.exec(h);
  if (ip) {
    const a = Number(ip[1]), b = Number(ip[2]);
    if (a === 0 || a === 10 || a === 127 || a >= 224 || (a === 169 && b === 254) || (a === 172 && b >= 16 && b < 32) ||
      (a === 192 && b === 168) || (a === 100 && b >= 64 && b < 128)) return null;
  }
  return u;
}

/** Follows redirects by hand so that every hop is checked. */
export async function fetchChecked(url, init, self) {
  let u = url;
  for (let i = 0; i < 6; i++) {
    const r = await fetch(u.toString(), { ...init, redirect: "manual" });
    const loc = r.headers.get("Location");
    if (![301, 302, 303, 307, 308].includes(r.status) || !loc) return { res: r, url: u };
    if (r.body) await r.body.cancel();
    const next = safeTarget(new URL(loc, u).toString(), self);
    if (!next) throw new Error("bad redirect");
    u = next;
  }
  throw new Error("too many redirects");
}
