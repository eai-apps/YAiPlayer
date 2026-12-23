// Relay for playlists, guides, pictures and streams of a signed-in account.
import { fail, readTicket, tooFast, safeTarget, fetchChecked, textFromB64u, b64uText } from "../_lib/common.js";

const UA = "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36 YAiPlayer";

export function rewriteManifest(text, base, link) {
  const abs = (u) => { try { return new URL(u, base).toString(); } catch { return null; } };
  const wrap = (u) => { const a = abs(u); return a && /^https?:/.test(a) ? link(a) : u; };
  return text.split(/\r?\n/).map((line) => {
    if (!line.trim()) return line;
    if (line[0] === "#") return line.replace(/URI="([^"]+)"/g, (_m, u) => 'URI="' + wrap(u) + '"');
    return wrap(line.trim());
  }).join("\n");
}

function looksLikePage(chunk) {
  const s = new TextDecoder().decode(chunk.slice(0, 400)).trimStart().toLowerCase();
  return s.startsWith("<!doctype html") || s.startsWith("<html") || s.startsWith("<head") || s.startsWith("<script");
}

export async function onRequestGet({ request, env }) {
  const me = new URL(request.url);
  const t = me.searchParams.get("t") || "";
  const sub = await readTicket(env, t);
  if (!sub) return fail(401, "ticket");
  if (tooFast(sub)) return fail(429, "too_fast");
  let raw = "";
  try { raw = textFromB64u(me.searchParams.get("u") || ""); } catch { return fail(400, "bad_url"); }
  const target = safeTarget(raw, me.hostname);
  if (!target) return fail(400, "bad_url");

  const headers = { "User-Agent": UA, Accept: "*/*" };
  const range = request.headers.get("Range");
  if (range) headers.Range = range;
  let hit;
  try { hit = await fetchChecked(target, { headers, signal: request.signal }, me.hostname); }
  catch { return fail(502, "upstream"); }
  const { res, url } = hit;
  if (!res.ok || !res.body) return new Response(null, { status: res.status === 200 ? 502 : res.status });

  const ct = (res.headers.get("Content-Type") || "").toLowerCase();
  const out = new Headers({ "Cache-Control": ct.startsWith("image/") ? "private, max-age=86400" : "no-store", "X-Content-Type-Options": "nosniff", "Content-Security-Policy": "sandbox" });
  for (const h of ["Content-Range", "Accept-Ranges"]) if (res.headers.get(h)) out.set(h, res.headers.get(h));

  const reader = res.body.getReader();
  const first = await reader.read();
  const head = first.value || new Uint8Array(0);
  if (looksLikePage(head)) { reader.cancel(); return fail(415, "web_page"); }

  const start = new TextDecoder().decode(head.slice(0, 4096));
  if (/^\uFEFF?\s*#EXTM3U/.test(start) && me.searchParams.get("m") === "stream") {
    const parts = [head];
    let size = head.length;
    for (;;) {
      const n = await reader.read();
      if (n.done) break;
      size += n.value.length;
      if (size > 4e6) { reader.cancel(); return fail(413, "too_big"); }
      parts.push(n.value);
    }
    const text = await new Blob(parts).text();
    const link = (a) => "/api/get?m=stream&t=" + encodeURIComponent(t) + "&u=" + b64uText(a);
    out.set("Content-Type", "application/vnd.apple.mpegurl");
    return new Response(rewriteManifest(text, url, link), { status: 200, headers: out });
  }
  // Never hand active content back under our own origin.
  out.set("Content-Type", /html|javascript|svg/.test(ct) ? "text/plain; charset=utf-8" : ct || "application/octet-stream");
  if (!res.headers.get("Content-Encoding") && res.headers.get("Content-Length")) out.set("Content-Length", res.headers.get("Content-Length"));
  const { readable, writable } = new TransformStream();
  (async () => {
    const w = writable.getWriter();
    try { await w.write(head); w.releaseLock(); reader.releaseLock(); await res.body.pipeTo(writable); }
    catch { try { await writable.abort(); } catch { /* closed */ } }
  })();
  return new Response(readable, { status: res.status, headers: out });
}
