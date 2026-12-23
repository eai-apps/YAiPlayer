import { Source, S } from "../app/state";
import { isDemo } from "../app/config";
import { Catalog, Channel, auth } from "./catalog";
import { getJson, open } from "./net";
import { xtreamApi } from "./xtream";
import { shortEpg } from "./portal";
import { dbGet, dbSet } from "./db";
import { parseXmltvStream } from "./xmltv";

export interface Prog { a: number; b: number; t: string; d?: string; id?: string }

var data: { [src: string]: { [key: string]: Prog[] } } = {};
var asked: { [k: string]: number } = {};
var listeners: (() => void)[] = [];
export function onEpg(fn: () => void): () => void {
  listeners.push(fn);
  return function () { listeners = listeners.filter(function (x) { return x !== fn; }); };
}
function changed(): void { listeners.slice().forEach(function (f) { f(); }); }

export function norm(s: string): string { return String(s || "").toLowerCase().replace(/\b(hd|fhd|uhd|4k|sd|hevc)\b/g, "").replace(/[^a-zа-яё0-9]+/gi, ""); }

export function progs(src: string, c: Channel): Prog[] {
  var d = data[src];
  if (!d) return [];
  var list = d["#" + c.id] || (c.epg && d[c.epg.toLowerCase()]) || d["~" + norm(c.name)] || [];
  var shift = S.settings.tzShift * 60000;
  return shift ? list.map(function (p) { return { a: p.a + shift, b: p.b + shift, t: p.t, d: p.d, id: p.id }; }) : list;
}
export function nowNext(src: string, c: Channel): { now: Prog | null; next: Prog | null } {
  var l = progs(src, c);
  var t = Date.now();
  for (var i = 0; i < l.length; i++) if (l[i].b > t) return l[i].a <= t ? { now: l[i], next: l[i + 1] || null } : { now: null, next: l[i] };
  return { now: null, next: null };
}

function b64text(s: string): string {
  try { return decodeURIComponent(Array.prototype.map.call(atob(s), function (c: string) { return "%" + ("0" + c.charCodeAt(0).toString(16)).slice(-2); }).join("")); }
  catch (e) { return s; }
}
function clean(s: any): string { return String(s || "").replace(/<[^>]+>/g, "").replace(/&quot;/g, '"').replace(/&amp;/g, "&").replace(/&#0?39;|&apos;/g, "'").replace(/&lt;/g, "<").replace(/&gt;/g, ">").trim(); }

/** Guide of one channel, asked when it is looked at (Xtream and portals). */
export async function ask(s: Source, c: Channel, full?: boolean): Promise<void> {
  if (s.type !== "xtream" && s.type !== "stalker") return;
  var k = s.id + "|" + c.id + (full ? "|full" : "");
  if (asked[k] && Date.now() - asked[k] < 15 * 60000) return;
  asked[k] = Date.now();
  try {
    var list: Prog[] = [];
    if (s.type === "xtream") {
      var j = await getJson(xtreamApi(auth(s), full ? "get_simple_data_table" : "get_short_epg", "&stream_id=" + encodeURIComponent(c.id) + (full ? "" : "&limit=8")));
      list = ((j && j.epg_listings) || []).map(function (e: any): Prog {
        return { a: Number(e.start_timestamp) * 1000, b: Number(e.stop_timestamp || e.end_timestamp) * 1000, t: clean(b64text(e.title)), d: clean(b64text(e.description || "")), id: String(e.start || "") };
      });
    } else {
      list = (await shortEpg(s, c.id)).map(function (e: any): Prog { return { a: Number(e.start_timestamp) * 1000, b: Number(e.stop_timestamp) * 1000, t: clean(e.name), d: clean(e.descr), id: String(e.id || "") }; });
    }
    list = list.filter(function (p) { return p.a > 0 && p.b > p.a; }).sort(function (x, y) { return x.a - y.a; });
    if (!list.length) return;
    if (!data[s.id]) data[s.id] = {};
    data[s.id]["#" + c.id] = list;
    changed();
  } catch (e) { delete asked[k]; }
}

/** Whole XMLTV guide of a playlist, in the background and only for its own channels. */
export async function loadGuide(s: Source, cat: Catalog, fresh?: boolean): Promise<void> {
  if (isDemo() && s.id === "demo") { data[s.id] = demoGuide(cat); changed(); return; }
  var url = s.epgUrl || cat.epgUrl;
  if (!url) return;
  if (!fresh) {
    if (data[s.id] && asked["g" + s.id]) return;
    asked["g" + s.id] = Date.now();
    var saved = await dbGet("epg:" + s.id);
    if (saved && Date.now() - saved.at < 12 * 3600000) { data[s.id] = saved.d; changed(); return; }
  }
  try {
    var buf = new Uint8Array(await (await open(url, 120000)).arrayBuffer());
    if (buf[0] === 0x1f && buf[1] === 0x8b) { var pako: any = await import("pako"); buf = (pako.ungzip || pako["default"].ungzip)(buf); }
    data[s.id] = await index(buf, cat);
    dbSet("epg:" + s.id, { at: Date.now(), d: data[s.id] });
    changed();
  } catch (e) { delete asked["g" + s.id]; }
}

function idle(): Promise<void> { return new Promise(function (ok) { setTimeout(ok, 0); }); }

export async function index(buf: Uint8Array, cat: Catalog): Promise<{ [k: string]: Prog[] }> {
  var want: { [k: string]: string } = {};
  var names: { [k: string]: boolean } = {};
  cat.channels.forEach(function (c) { if (c.epg) want[c.epg.toLowerCase()] = c.epg.toLowerCase(); names[norm(c.name)] = true; });
  var out: { [k: string]: Prog[] } = {};
  var dec: any = new TextDecoder("utf-8");
  var rest = "";
  var STEP = 1 << 20; // one megabyte at a time, so the remote control never freezes
  var from = Date.now() - 4 * 86400000, to = Date.now() + 3 * 86400000;
  for (var p = 0; p < buf.length; p += STEP) {
    var text = rest + dec.decode(buf.subarray(p, p + STEP), { stream: true });
    var re = /<channel[^>]*id="([^"]*)"[^>]*>([\s\S]*?)<\/channel>/g, m: RegExpExecArray | null;
    while ((m = re.exec(text))) {
      var id = clean(m[1]).toLowerCase();
      if (want[id]) continue;
      var dn = m[2].match(/<display-name[^>]*>([^<]*)/g) || [];
      for (var i = 0; i < dn.length; i++) { var n = norm(clean(dn[i].replace(/<[^>]*>/, ""))); if (n && names[n]) { want[id] = "~" + n; break; } }
    }
    var end = Math.max(text.lastIndexOf("</programme>"), text.lastIndexOf("</channel>"));
    var done = end < 0 ? "" : text.slice(0, end + 12);
    rest = end < 0 ? text : text.slice(end + 12);
    parseXmltvStream(done).forEach(function (x) {
      var key = want[clean(x.channel).toLowerCase()];
      if (!key || x.stop < from || x.start > to) return;
      (out[key] = out[key] || []).push({ a: x.start, b: x.stop, t: clean(x.title), d: clean(x.desc).slice(0, 400) });
    });
    await idle();
  }
  for (var k in out) out[k].sort(function (a, b) { return a.a - b.a; });
  return out;
}

function demoGuide(cat: Catalog): { [k: string]: Prog[] } {
  var names = ["Утренний выпуск", "Большое путешествие", "Кино на вечер", "Новости", "Мир вокруг нас", "Музыкальный час"];
  var out: { [k: string]: Prog[] } = {};
  var h = Math.floor(Date.now() / 3600000) * 3600000;
  cat.channels.forEach(function (c, i) {
    out["#" + c.id] = [];
    for (var n = -6; n < 14; n++) out["#" + c.id].push({ a: h + n * 3600000, b: h + (n + 1) * 3600000, t: names[(i + n + 60) % 6], d: "Описание передачи: о чём выпуск, кто в нём участвует и что будет дальше." });
  });
  return out;
}
export function forgetGuide(): void { data = {}; asked = {}; }
