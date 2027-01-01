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

// Video does not go through our servers (owner, 01.01.2027): only lists, guides and pictures.
const MAX_TEXT = 300e6, MAX_PICTURE = 8e6;
const textBytes = (b) => b.every((c) => c >= 32 || c === 9 || c === 10 || c === 12 || c === 13);
function pictureType(b) {
  const at = (i, s) => [...s].every((ch, k) => b[i + k] === ch.charCodeAt(0));
  if (at(0, "\x89PNG")) return "image/png";
  if (at(0, "\xff\xd8\xff")) return "image/jpeg";
  if (at(0, "GIF8")) return "image/gif";
  if (at(0, "RIFF") && at(8, "WEBP")) return "image/webp";
  if (at(0, "\x00\x00\x01\x00")) return "image/x-icon";
  if (at(0, "BM")) return "image/bmp";
  return "";
}
/** The body passed on chunk by chunk, cut off as soon as it turns out to be something else. */
function guarded(first, reader, ok, max) {
  let size = 0, head = first;
  return new ReadableStream({
    async pull(c) {
      const n = head ? { value: head, done: false } : await reader.read();
      head = null;
      if (n.done) return c.close();
      size += n.value.length;
      if (size > max || !ok(n.value)) { reader.cancel(); return c.error(new Error("video_off")); }
      c.enqueue(n.value);
    },
    cancel() { return reader.cancel(); }
  });
}
async function lists(res) {
  if (res.headers.get("Content-Encoding") && !/^(gzip|br|deflate)$/i.test(res.headers.get("Content-Encoding"))) return fail(415, "video_off");
  let reader = res.body.getReader();
  let first = await reader.read();
  let head = first.value || new Uint8Array(0);
  if (head[0] === 0x1f && head[1] === 0x8b) { // a packed guide is opened here, so that it can be looked into
    const whole = guarded(head, reader, () => true, MAX_TEXT).pipeThrough(new DecompressionStream("gzip"));
    reader = whole.getReader();
    first = await reader.read();
    head = first.value || new Uint8Array(0);
  }
  const out = new Headers({ "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff", "Content-Security-Policy": "sandbox" });
  const picture = pictureType(head);
  if (picture) {
    out.set("Content-Type", picture);
    out.set("Cache-Control", "private, max-age=86400");
    return new Response(guarded(head, reader, () => true, MAX_PICTURE), { status: 200, headers: out });
  }
  if (looksLikePage(head)) { reader.cancel(); return fail(415, "web_page"); }
  if (!textBytes(head)) { reader.cancel(); return fail(415, "video_off"); }
  const s = new TextDecoder().decode(head.slice(0, 100)).trimStart();
  out.set("Content-Type", s[0] === "{" || s[0] === "[" ? "application/json" : "text/plain; charset=utf-8");
  return new Response(guarded(head, reader, textBytes, MAX_TEXT), { status: 200, headers: out });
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

  const video = env.RELAY_VIDEO === "1"; // tests only
  if (!video && me.searchParams.get("m") === "stream") return fail(403, "video_off");
  const headers = { "User-Agent": UA, Accept: "*/*" };
  const range = video && request.headers.get("Range"); // a piece from the middle of a file cannot be told from anything
  if (range) headers.Range = range;
  let hit;
  try { hit = await fetchChecked(target, { headers, signal: request.signal }, me.hostname); }
  catch { return fail(502, "upstream"); }
  const { res, url } = hit;
  if (!res.ok || !res.body) return new Response(null, { status: res.status === 200 ? 502 : res.status });
  if (!video) return lists(res);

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
