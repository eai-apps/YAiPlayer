// Local stand-in for Cloudflare Pages: the built site, the real functions, a small account server with real encryption.
import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import { webcrypto as wc } from "node:crypto";
import "./server.mjs";
import * as v1 from "../functions/api/v1/[[path]].js";
import * as ticket from "../functions/api/ticket.js";
import * as get from "../functions/api/get.js";
import { spawn } from "node:child_process";
import * as check from "../functions/api/check.js";
import * as portal from "../functions/api/portal.js";
import * as middle from "../functions/api/_middleware.js";

const gw = spawn(process.env.GW_EXE || "/tmp/gw/msx-gateway", ["-video", "-listen", "127.0.0.1:4186", "-inner", "127.0.0.1:18891", "-check", "http://127.0.0.1:4173/api/check", "-bin", process.env.GW_BIN || "/tmp/gw/bin", "-tmp", "/tmp/gwseg", "-web", "127.0.0.1:4187", "-webhost", "127.0.0.1:4187", "-site", "http://127.0.0.1:4173", "-test-allow-loopback"], { stdio: "inherit" });
process.on("exit", () => gw.kill());
for (const s of ["SIGTERM", "SIGINT"]) process.on(s, () => process.exit());

const real = globalThis.fetch;
globalThis.fetch = (u, i) => real(String(u).replace(/^http:\/\/(iptv|portal)\.test/, "http://127.0.0.1:4180"), i);

const b64u = (b) => Buffer.from(b).toString("base64url");
const seal = async (key, plain) => {
  const iv = wc.getRandomValues(new Uint8Array(12));
  const k = await wc.subtle.importKey("raw", key, "AES-GCM", false, ["encrypt"]);
  return Buffer.concat([iv, Buffer.from(await wc.subtle.encrypt({ name: "AES-GCM", iv }, k, plain))]);
};
const te = new TextEncoder();
const dataKey = wc.getRandomValues(new Uint8Array(32));
const salt = wc.getRandomValues(new Uint8Array(16));
const pk = await wc.subtle.importKey("raw", te.encode("demo-pass"), "PBKDF2", false, ["deriveBits"]);
const pw = new Uint8Array(await wc.subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt, iterations: 310000 }, pk, 256));
const wrappedByPassword = b64u(await seal(pw, dataKey));
const sec = async (o) => b64u(await seal(dataKey, te.encode(JSON.stringify(o))));
const records = [
  { id: "src-x", kind: "source", profileId: "main", rev: 1, data: { type: "xtream", name: "Икстрим", url: "http://iptv.test" }, secret: await sec({ username: "u", password: "p" }) },
  { id: "src-s", kind: "source", profileId: "main", rev: 2, data: { type: "stalker", name: "Портал", url: "http://portal.test/c/" }, secret: await sec({ mac: "00:1A:79:00:00:01" }) },
  { id: "src-m", kind: "source", profileId: "kid", rev: 3, data: { type: "m3u", name: "Список" }, secret: await sec({ url: "http://iptv.test/list.m3u" }) },
  { id: "ps_none", kind: "profile_sources", profileId: "none", rev: 5, data: { sources: [] } },
  { id: "fav_1", kind: "favorite", profileId: "main", rev: 4, data: { source: "src-x", items: [{ t: "LIVE", rid: "11", name: "Икс 1" }] } }
];
const TOKEN = "t".repeat(40);
let wrap = null, polls = 0;
const sent = [];
async function forDevice(devicePub) {
  const eph = await wc.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, true, ["deriveBits"]);
  const pub = await wc.subtle.importKey("raw", Buffer.from(devicePub, "base64url"), { name: "ECDH", namedCurve: "P-256" }, false, []);
  const shared = await wc.subtle.deriveBits({ name: "ECDH", public: pub }, eph.privateKey, 256);
  const hk = await wc.subtle.importKey("raw", shared, "HKDF", false, ["deriveBits"]);
  const key = await wc.subtle.deriveBits({ name: "HKDF", hash: "SHA-256", salt: new Uint8Array(0), info: te.encode("yai-key-transfer-v1") }, hk, 256);
  return b64u(Buffer.concat([Buffer.from(await wc.subtle.exportKey("raw", eph.publicKey)), await seal(key, dataKey)]));
}
const env = {
  TICKET_KEY: "local-test-key-local-test-key-local",
  RELAY_VIDEO: "1",
  API: { fetch: async (url, init = {}) => {
    const p = new URL(url).pathname.slice(4), H = new Headers(init.headers), J = (o, s = 200) => new Response(JSON.stringify(o), { status: s, headers: { "Content-Type": "application/json" } });
    const body = init.body ? JSON.parse(init.body) : {};
    const acc = { id: "acc", login: "demo" };
    if (p === "auth/login") return body.login === "demo" && body.password === "demo-pass" ? J({ token: TOKEN, account: acc, keys: { keySalt: b64u(salt), wrappedByPassword } }) : J({ error: { code: "bad_login" } }, 401);
    if (p === "pair/start") { wrap = await forDevice(body.devicePub); polls = 0; return J({ code: "ABC-DEF", pollToken: "x", expiresIn: 600, url: "https://yaiplayer.pages.dev/#/pair?code=ABC-DEF" }, 201); }
    if (p === "pair/poll") return ++polls < 2 || !globalThis.confirmPair ? J({ status: "waiting" }) : J({ status: "ok", token: TOKEN, account: acc, keys: { wrappedForDevice: wrap } });
    if (H.get("Authorization") !== "Bearer " + TOKEN) return J({ error: { code: "unauthorized" } }, 401);
    if (p === "account") return J(acc);
    if (p === "profiles") return J([{ id: "main", name: "Главный", isMain: true }, { id: "kid", name: "Дети", isMain: false, shareSources: true }, { id: "none", name: "Пустой", isMain: false, shareSources: true }]);
    if (p === "sync" && init.method === "POST") { sent.push(...body.changes); return J({ applied: body.changes.map((c, i) => ({ id: c.id, rev: 100 + i })), conflicts: [] }); }
    if (p === "sync") return J({ records, cursor: 5, more: false });
    return J({});
  } }
};
const dist = path.resolve("dist");
const mime = { ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".json": "application/json", ".png": "image/png", ".woff2": "font/woff2", ".woff": "font/woff" };
http.createServer(async (q, r) => {
  const u = new URL(q.url, "http://127.0.0.1:4173");
  if (u.pathname === "/__confirm") { globalThis.confirmPair = true; r.end("ok"); return; }
  if (u.pathname === "/__sent") { r.end(JSON.stringify(sent)); return; }
  if (u.pathname.startsWith("/api/")) {
    const chunks = []; for await (const c of q) chunks.push(c);
    const ac = new AbortController(); r.on("close", () => ac.abort());
    const request = new Request(u, { method: q.method, headers: q.headers, body: chunks.length ? Buffer.concat(chunks) : undefined, signal: ac.signal });
    const c = { request, env, params: {} };
    const res = await middle.onRequest({ request, env, next: async () => {
      if (u.pathname.startsWith("/api/v1/")) { c.params.path = u.pathname.slice(8).split("/"); return v1.onRequest(c); }
      if (u.pathname === "/api/ticket") return ticket.onRequestPost(c);
      if (u.pathname === "/api/check") return check.onRequestGet(c);
      if (u.pathname === "/api/get") return get.onRequestGet(c);
      return portal.onRequestPost(c);
    } });
    r.writeHead(res.status, Object.fromEntries(res.headers));
    try { if (res.body) for await (const x of res.body) if (!r.destroyed) r.write(x); } catch { /* player left */ }
    r.end();
    return;
  }
  let f = path.join(dist, decodeURIComponent(u.pathname)); if (f.endsWith("/")) f += "index.html";
  if (!f.startsWith(dist) || !fs.existsSync(f)) { r.writeHead(404); r.end(); return; }
  r.writeHead(200, { "Access-Control-Allow-Origin": "*", "Content-Type": mime[path.extname(f)] || "application/octet-stream" }); fs.createReadStream(f).pipe(r);
}).listen(4173, "127.0.0.1");
