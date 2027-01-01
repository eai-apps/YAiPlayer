import { S } from "../app/state";
import { config } from "../app/config";
import { door } from "../app/door";
import { b64u } from "../account/crypto";
import { L } from "../app/i18n";

export class NetError extends Error {
  code: string;
  constructor(code: string) { super(code); this.code = code; (this as any).netCode = code; }
}

export function netText(e: any): string {
  var c = (e && (e.netCode || e.code || e.message)) || "";
  if (c === "need_login") return L(
    "Этот адрес браузер не может открыть напрямую. Войдите в аккаунт YAiPlayer, и он откроется через наш сервер.",
    "The browser cannot open this address directly. Sign in to YAiPlayer and it will open through our server.",
    "Der Browser kann diese Adresse nicht direkt öffnen. Melden Sie sich bei YAiPlayer an.");
  if (c === "empty") return L("В этом плейлисте нет каналов.", "There are no channels in this playlist.", "Diese Playlist enthält keine Kanäle.");
  if (c === "web_page" || c === "not_playlist") return L("По этому адресу не плейлист, а обычная страница. Проверьте ссылку.", "This address is a web page, not a playlist. Check the link.", "Diese Adresse ist keine Playlist. Bitte Link prüfen.");
  if (c === "auth") return L("Сервер не принял логин или пароль.", "The server did not accept the login or password.", "Login oder Passwort wurde abgelehnt.");
  if (c === "portal_refused" || c === "portal_empty") return L("Портал не принял этот MAC-адрес.", "The portal refused this MAC address.", "Das Portal hat diese MAC-Adresse abgelehnt.");
  if (/^(http|portal)_?\d/.test(c)) return L("Сервер провайдера ответил ошибкой ", "The provider answered with error ", "Fehler vom Anbieter ") + c.replace(/\D/g, "") + ".";
  if (c === "timeout") return L("Сервер провайдера не ответил вовремя.", "The provider did not answer in time.", "Der Anbieter hat nicht rechtzeitig geantwortet.");
  if (c === "ticket") return L("Сеанс закончился. Войдите в аккаунт ещё раз.", "The session has ended. Please sign in again.", "Sitzung abgelaufen. Bitte neu anmelden.");
  if (c === "bad_url") return L("Адрес записан неверно.", "The address is not valid.", "Die Adresse ist ungültig.");
  return L("Сервер провайдера недоступен.", "The provider is not reachable.", "Der Anbieter ist nicht erreichbar.");
}

var ticket = "";
var ticketExp = 0;
var asking: Promise<string> | null = null;

export function dropTicket(): void { ticket = ""; ticketExp = 0; asking = null; }

export function getTicket(): Promise<string> {
  if (!S.token) return Promise.reject(new NetError("need_login"));
  if (ticket && ticketExp - 600 > Date.now() / 1000) return Promise.resolve(ticket);
  if (!asking) {
    asking = door("/ticket", { method: "POST", headers: { Authorization: "Bearer " + S.token } }).then(function (r) {
      if (!r.ok) throw new NetError(r.status === 401 ? "ticket" : "network");
      return r.json();
    }).then(function (j: any) { ticket = j.ticket; ticketExp = j.exp; asking = null; return ticket; }, function (e) { asking = null; throw e; });
  }
  return asking;
}

var gwUp = false;
var gwAsked = 0;
export function gateway(): boolean { return gwUp; }
/** Is our stream server there? Asked again every few minutes; without it Cloudflare helps as far as it can. */
export function wakeGateway(): Promise<boolean> {
  if (gwAsked && Date.now() - gwAsked < (gwUp ? 300000 : 30000)) return Promise.resolve(gwUp);
  gwAsked = Date.now();
  return timed(config.gw + "/health", 6000).then(function (r) { gwUp = r.ok; return gwUp; }, function () { gwUp = false; return false; });
}
export function gwUrl(path: string, url: string, more?: string): string {
  return config.gw + path + "?t=" + encodeURIComponent(ticket) + "&u=" + b64u(new TextEncoder().encode(url)) + (more || "");
}

/** Relay address if a ticket is already in hand (for pictures), else "". */
export function relayNow(url: string, stream?: boolean): string {
  if (!ticket) return "";
  if (gwUp) return gwUrl("/get", url, stream ? "&m=stream" : "");
  return config.cf + "/get?" + (stream ? "m=stream&" : "") + "t=" + encodeURIComponent(ticket) + "&u=" + b64u(new TextEncoder().encode(url));
}
export function relay(url: string, stream?: boolean): Promise<string> {
  return getTicket().then(function () { return relayNow(url, stream); });
}

/** A picture address the page is allowed to load. */
export function pic(url?: string): string {
  if (!url || !/^https?:\/\//.test(url)) return "";
  if (url.indexOf("image.tmdb.org/t/p/") > 0) url = url.replace(/\/t\/p\/(original|w500|w780|w1280|w600_and_h900_bestv2)\//, "/t/p/w342/"); // a full-size poster chokes a TV
  if (url.indexOf("https:") === 0 || location.protocol === "http:") return url;
  return relayNow(url);
}

/** Where a big file can be fetched from by the guide worker: our server, then Cloudflare, or the address itself for guests. */
export async function addresses(url: string): Promise<string[]> {
  if (!S.token) return [url];
  await wakeGateway();
  await getTicket();
  var cf = config.cf + "/get?t=" + encodeURIComponent(ticket) + "&u=" + b64u(new TextEncoder().encode(url));
  if (cf.charAt(0) === "/") cf = location.origin + cf;
  return gwUp ? [gwUrl("/get", url), cf] : [cf];
}

function timed(url: string, ms: number): Promise<Response> {
  return new Promise(function (ok, bad) {
    var t = setTimeout(function () { bad(new NetError("timeout")); }, ms);
    fetch(url).then(function (r) { clearTimeout(t); ok(r); }, function () { clearTimeout(t); bad(new NetError("network")); });
  });
}

/** Signed in: through the relay. Guest: directly, which works only for servers that allow browsers. */
export async function open(url: string, ms?: number): Promise<Response> {
  if (!/^https?:\/\/[^\s/]+/i.test(url)) throw new NetError("bad_url");
  var wait = ms || 45000;
  if (S.token) {
    await wakeGateway();
    var r: Response;
    try { r = await timed(await relay(url), wait); }
    catch (e) { if (!gwUp || (e as any).netCode !== "network") throw e; gwUp = false; r = await timed(await relay(url), wait); }
    if (r.ok) return r;
    var code = "http_" + r.status;
    try { var j = await r.json(); if (j && j.error) code = j.error.code; } catch (e) { /* no body */ }
    if (code === "ticket") dropTicket();
    throw new NetError(code);
  }
  var d: Response;
  try { d = await timed(url, wait); }
  catch (e) { throw new NetError((e as any).netCode === "timeout" ? "timeout" : "need_login"); }
  if (!d.ok) throw new NetError("http_" + d.status);
  return d;
}

export async function getJson(url: string): Promise<any> {
  var text = await (await open(url)).text();
  try { return JSON.parse(text); } catch (e) { throw new NetError("not_playlist"); }
}

export async function portalCall(api: string, mac: string, token: string | null, params: any): Promise<{ js: any; api: string }> {
  var t = await getTicket();
  await wakeGateway();
  var tz = "";
  try { tz = Intl.DateTimeFormat().resolvedOptions().timeZone; } catch (e) { tz = ""; }
  var r: Response;
  var o = { method: "POST", headers: { "Content-Type": "application/json", "X-Ticket": t }, body: JSON.stringify({ api: api, mac: mac, token: token || "", tz: tz, params: params }) };
  // portal and stream must come from one address: many portals tie the link to it
  try { r = await fetch((gwUp ? config.gw : config.cf) + "/portal", o); }
  catch (e) { throw new NetError("network"); }
  var j: any = await r.json().catch(function () { return null; });
  if (!r.ok || !j) throw new NetError((j && j.error && j.error.code) || "http_" + r.status);
  return j;
}

/** Days of one portal channel gathered by our server. null: the server there is an older one. */
export async function guideCall(b: { api: string; mac: string; token: string; ch: string; days: string[] }): Promise<any[] | null> {
  if (!gwUp || oldGw) return null;
  var tz = "";
  try { tz = Intl.DateTimeFormat().resolvedOptions().timeZone; } catch (e) { tz = ""; }
  var r = await fetch(config.gw + "/guide", { method: "POST", headers: { "Content-Type": "application/json", "X-Ticket": await getTicket() }, body: JSON.stringify({ api: b.api, mac: b.mac, token: b.token, tz: tz, ch: b.ch, days: b.days }) });
  if (r.status === 404) { oldGw = true; return null; }
  var j: any = await r.json()["catch"](function () { return null; });
  if (!r.ok || !j) throw new NetError((j && j.error && j.error.code) || "http_" + r.status);
  return j.rows || [];
}
var oldGw = false;

/** Tells our server in a few words what this screen could not play. No addresses. */
export function report(msg: string): void {
  if (!gwUp || !ticket) return;
  fetch(config.gw + "/log?t=" + encodeURIComponent(ticket), { method: "POST", body: JSON.stringify({ msg: msg.replace(/https?:\/\/\S+/g, "<url>").slice(0, 380), ua: navigator.userAgent }) }).then(undefined, function () { /* only a hint */ });
}
