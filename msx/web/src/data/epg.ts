import { Source, S } from "../app/state";
import { isDemo, config } from "../app/config";
import { Catalog, Channel, auth } from "./catalog";
import { getJson, addresses } from "./net";
import { xtreamApi } from "./xtream";
import * as portal from "./portal";
import { Prog, lines, norm, plain } from "./guide-cut";
import { Meta, Order, readMeta, readChannels, runOrder, dropGuide, holdWork } from "./guide-store";

import { stale, setBusy } from "./refresh";
import { poke } from "../account/reports";
export type { Prog };
export { norm };
var DAY = 86400000;

/** What is in memory: only channels that were on the screen. */
var data: { [src: string]: { [ch: string]: Prog[] } } = {};
var kept = 0;
var metas: { [src: string]: Meta | null } = {};
var asked: { [k: string]: number } = {};
var busy: { [src: string]: boolean } = {};
var listeners: (() => void)[] = [];
export function onEpg(fn: () => void): () => void {
  listeners.push(fn);
  return function () { listeners = listeners.filter(function (x) { return x !== fn; }); };
}
var telling = 0;
function changed(): void { if (!telling) telling = window.setTimeout(function () { telling = 0; listeners.slice().forEach(function (f) { f(); }); }, 60); }

/** How far back a channel's guide is shown: its archive, but never less than the setting. */
export function backDays(c?: Channel): number { return Math.min(14, Math.max(S.settings.guideBack, (c && c.arch) || 0)); }
/** A guide download is running and this channel has nothing yet. */
export function waiting(src: string): boolean { return !!busy[src]; }

function put(src: string, ch: string, l: Prog[]): void {
  if (kept > 500) { data = {}; kept = 0; } // a TV has little memory; whatever is on the screen is asked again
  if (!data[src]) data[src] = {};
  if (!data[src][ch]) kept++;
  data[src][ch] = l;
}
export function progs(src: string, c: Channel): Prog[] {
  var list = (data[src] && data[src][c.id]) || [];
  var shift = S.settings.tzShift * 60000;
  return shift ? list.map(function (p) { return { a: p.a + shift, b: p.b + shift, t: p.t, d: p.d, id: p.id, arch: p.arch }; }) : list;
}
export function nowNext(src: string, c: Channel): { now: Prog | null; next: Prog | null } {
  var l = (data[src] && data[src][c.id]) || [], shift = S.settings.tzShift * 60000, t = Date.now() - shift;
  var lo = 0, hi = l.length;
  while (lo < hi) { var mid = (lo + hi) >> 1; if (l[mid].b > t) hi = mid; else lo = mid + 1; }
  var move = function (p: Prog | undefined): Prog | null { return !p ? null : shift ? { a: p.a + shift, b: p.b + shift, t: p.t, d: p.d, id: p.id, arch: p.arch } : p; };
  var x = l[lo];
  return !x ? { now: null, next: null } : x.a <= t ? { now: move(x), next: move(l[lo + 1]) } : { now: null, next: move(x) };
}

function b64text(s: string): string {
  try { return decodeURIComponent(Array.prototype.map.call(atob(s), function (c: string) { return "%" + ("0" + c.charCodeAt(0).toString(16)).slice(-2); }).join("")); }
  catch (e) { return s; }
}
/** Two guides of one channel: where they overlap, the first one is right. */
export function merge(a: Prog[], b: Prog[]): Prog[] {
  if (!a.length) return b;
  var out = a.concat(b.filter(function (x) { return !a.some(function (y) { return x.a < y.b - 60000 && x.b > y.a + 60000; }); }));
  return out.sort(function (x, y) { return x.a - y.a; });
}

/** Guide of one channel. full: every day the settings and its archive ask for; else what is on now. */
export async function ask(s: Source, c: Channel, full?: boolean): Promise<void> {
  if (isDemo() && s.id === "demo") return;
  await stored(s, [c]);
  if (s.type !== "xtream" && s.type !== "stalker") return;
  var k = s.id + "|" + c.id, have = data[s.id] && data[s.id][c.id];
  if (asked[k + "|full"] && Date.now() - asked[k + "|full"] < 20 * 60000 && have) return;
  if (!full && ((asked[k] && Date.now() - asked[k] < 10 * 60000 && have) || (have && nowNext(s.id, c).now))) return;
  var mark = full ? k + "|full" : k;
  if (asked[mark] && Date.now() - asked[mark] < 30000) return; // on its way, or just answered with nothing
  asked[mark] = Date.now();
  try {
    var list: Prog[] = [];
    if (s.type === "xtream") {
      var j = await getJson(xtreamApi(auth(s), full ? "get_simple_data_table" : "get_short_epg", "&stream_id=" + encodeURIComponent(c.id) + (full ? "" : "&limit=8")));
      list = ((j && j.epg_listings) || []).map(function (e: any): Prog {
        return { a: Number(e.start_timestamp) * 1000, b: Number(e.stop_timestamp || e.end_timestamp) * 1000, t: plain(b64text(e.title)), d: plain(b64text(e.description || "")), id: String(e.start || "") };
      });
    } else if (full) {
      if (!have) ask(s, c); // now and next come at once, the days a little later
      list = await portal.days(s, c.id, backDays(c), S.settings.guideAhead);
    } else list = await portal.shortEpg(s, c.id);
    list = list.filter(function (p) { return p.a > 0 && p.b > p.a; }).sort(function (x, y) { return x.a - y.a; });
    if (!list.length) return;
    have = (data[s.id] && data[s.id][c.id]) || [];
    put(s.id, c.id, full ? merge(list, have) : have.length ? merge(have, list) : list);
    changed();
  } catch (e) { if (full) delete asked[mark]; }
}

/** Channels now on the screen: from the stored guide at once, from the portal two at a time. */
var line: { s: Source; c: Channel }[] = [], running = 0, calm = 0;
export function look(s: Source, list: Channel[]): void {
  stored(s, list).then(function () {
    if (s.type !== "stalker" && s.type !== "xtream") return;
    clearTimeout(calm);
    calm = window.setTimeout(function () { // the portal is asked only when the list stands still
      line = list.filter(function (c) { return !nowNext(s.id, c).now; }).map(function (c) { return { s: s, c: c }; });
      next();
    }, 450);
  });
}
function next(): void {
  while (running < 2 && line.length) {
    var x = line.shift()!;
    running++;
    ask(x.s, x.c).then(function () { running--; next(); });
  }
}

/** Channels asked for lately: when a guide arrives or is opened from the store, they get theirs at once. */
var recent: { src: string; c: Channel }[] = [];
function refill(s: Source): Promise<void> { return stored(s, recent.filter(function (x) { return x.src === s.id; }).map(function (x) { return x.c; })); }

async function stored(s: Source, list: Channel[]): Promise<void> {
  list.forEach(function (c) { if (!recent.some(function (x) { return x.c === c; })) recent.push({ src: s.id, c: c }); });
  if (recent.length > 60) recent = recent.slice(-60);
  var m = metas[s.id], need: { [id: string]: Channel[] } = {}, any = false;
  if (!m) return;
  list.forEach(function (c) {
    if (data[s.id] && data[s.id][c.id]) return;
    var id = (c.epg && m!.map[c.epg.toLowerCase()]) || m!.map["~" + name(c)];
    if (id) { (need[id] = need[id] || []).push(c); any = true; }
  });
  if (!any) return;
  var got = await readChannels(s.id, m.gen, Object.keys(need)), fresh = false;
  for (var id in need) if (got[id]) { var l = lines(got[id]); need[id].forEach(function (c) { put(s.id, c.id, l); }); fresh = true; }
  if (fresh) changed();
}
function name(c: any): string { return c._n || (c._n = norm(c.name)); }

function guideUrl(s: Source, cat: Catalog): string {
  if (s.epgUrl || cat.epgUrl) return s.epgUrl || cat.epgUrl;
  if (s.type !== "xtream") return "";
  var a = auth(s);
  return a.base + "/xmltv.php?username=" + encodeURIComponent(a.username) + "&password=" + encodeURIComponent(a.password);
}

/** The whole guide of a playlist: from the store at once, from the network in the background, never on the page's own time. */
export async function loadGuide(s: Source, cat: Catalog, fresh?: boolean): Promise<void> {
  if (isDemo() && s.id === "demo") { if (!data[s.id]) { cat.channels.forEach(function (c, i) { put(s.id, c.id, demo(i)); }); changed(); } return; }
  var url = guideUrl(s, cat);
  if (!url || busy[s.id]) return;
  if (metas[s.id] === undefined) { metas[s.id] = await readMeta(s.id); if (metas[s.id]) await refill(s); }
  var m = metas[s.id], back = backMax(cat), now = Date.now();
  var set = S.srcSet && S.srcSet[s.id] && S.srcSet[s.id].epg, ahead = S.settings.guideAhead;
  // With the site's own interval only age counts; the stored window must still be as wide as asked.
  var ok = !!m && m.url === url && (set ? !stale(set, m.at, 0) && m.at - m.from >= (back - 1) * DAY && m.to - m.at >= (ahead - 1) * DAY
    : now - m.at < 12 * 3600000 && m.from <= now - (back - 1) * DAY && m.to >= now + (ahead - 1) * DAY);
  if (!fresh && (ok || (asked["g" + s.id] && now - asked["g" + s.id] < 30 * 60000))) return;
  asked["g" + s.id] = now;
  busy[s.id] = true;
  // let the screen open first; without a stored guide there is less reason to wait
  await new Promise<void>(function (go) { setTimeout(go, fresh ? 0 : m ? 9000 : 1500); });
  var ids: { [k: string]: 1 } = {}, names: { [k: string]: 1 } = {};
  cat.channels.forEach(function (c) { if (c.epg) ids[c.epg.toLowerCase()] = 1; var n = name(c); if (n) names[n] = 1; });
  try {
    var o: Order = { src: s.id, urls: await addresses(url), key: url, ids: ids, names: names, from: now - back * DAY, to: now + S.settings.guideAhead * DAY };
    var got = await work(o);
    metas[s.id] = got;
    poke();
    if (s.type === "m3u" || s.type === "file") delete data[s.id];
  } catch (e) { if (!m) asked["g" + s.id] = cut ? 0 : now - 28 * 60000; else if (cut) asked["g" + s.id] = 0; }
  cut = false;
  delete busy[s.id];
  await refill(s);
  changed();
}
function backMax(cat: Catalog): number { var d = S.settings.guideBack; cat.channels.forEach(function (c) { if (c.arch && c.arch > d) d = c.arch; }); return Math.min(14, d); }

var still = false, cut = false;
/** The player is open: heavy guide work waits. */
export function hold(on: boolean): void {
  if (on === still) return;
  still = on;
  setBusy(on);
  if (on) for (var k in busy) if (busy[k]) cut = true;
  holdWork(on);
  if (worker) worker.postMessage({ hold: on });
}
var worker: Worker | null = null, broken = false, wait: { [src: string]: { ok: (m: Meta) => void; bad: (e: Error) => void } } = {};
function work(o: Order): Promise<Meta> {
  if (!broken && !worker) try {
    worker = new Worker(config.guideWorker());
    worker.onmessage = function (e) { var w = wait[e.data.src]; delete wait[e.data.src]; if (!w) return; if (e.data.meta) w.ok(e.data.meta); else w.bad(new Error(e.data.err)); };
    worker.onerror = function () { broken = true; worker = null; for (var k in wait) wait[k].bad(new Error("worker")); wait = {}; };
  } catch (e) { broken = true; }
  if (!worker) return import("pako").then(function (p: any) { return runOrder(o, p.Inflate || p["default"].Inflate, 24); });
  return new Promise(function (ok, bad) { wait[o.src] = { ok: ok, bad: bad }; worker!.postMessage({ hold: still }); worker!.postMessage(o); });
}

function demo(i: number): Prog[] {
  var names = ["Утренний выпуск", "Большое путешествие", "Кино на вечер", "Новости", "Мир вокруг нас", "Музыкальный час"], out: Prog[] = [];
  var h = Math.floor(Date.now() / 3600000) * 3600000;
  for (var n = -72; n < 168; n++) out.push({ a: h + n * 3600000, b: h + (n + 1) * 3600000, t: names[(i + n + 600) % 6], d: "Описание передачи: о чём выпуск, кто в нём участвует и что будет дальше." });
  return out;
}
/** Everything of one playlist, or of all, is asked anew. */
export function forgetGuide(id?: string): void {
  if (id) { recent = recent.filter(function (x) { return x.src !== id; }); delete data[id]; delete metas[id]; delete asked["g" + id]; dropGuide(id); } else { data = {}; kept = 0; metas = {}; asked = {}; }
}
/** The wanted days changed: ask again, but keep showing what there is. */
export function forgetAsked(): void { asked = {}; }
