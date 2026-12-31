import { S, Source } from "../app/state";
import { stale, busyNow } from "./refresh";
import { poke } from "../account/reports";
import { isDemo } from "../app/config";
import { parseM3u } from "./m3u";
import { xtreamApi, xtreamLiveUrl, xtreamVodUrl, xtreamSeriesUrl } from "./xtream";
import { getJson, open, NetError } from "./net";
import * as portal from "./portal";
import { dbGet, dbSet, dbDel } from "./db";
import { demoCatalog, demoVod } from "./demo";
import { L } from "../app/i18n";

export interface Channel {
  id: string; name: string; num: string; group: string; url: string; logo?: string; epg?: string;
  cmd?: string; arch?: number; cu?: string; cuSrc?: string; cuFix?: number;
}
export interface Group { id: string; name: string }
export interface Vod {
  id: string; name: string; group: string; img?: string; year?: string; rating?: string; plot?: string; url: string; cmd?: string;
  genre?: string; cast?: string; series?: boolean; eps?: number[]; film?: boolean;
}
export interface Episode { id: string; name: string; season: number; num: number; url: string; cmd?: string; ep?: number; plot?: string }
export interface Catalog { channels: Channel[]; groups: Group[]; epgUrl: string; at: number }
export interface VodList { groups: Group[]; items: Vod[]; paged?: boolean; inFilms?: boolean; at?: number }

var mem: { [k: string]: any } = {};

function str(v: any): string { return v === null || v === undefined ? "" : String(v); }
function cats(j: any): Group[] {
  return (Array.isArray(j) ? j : []).map(function (c: any) { return { id: str(c.category_id), name: str(c.category_name) }; });
}

export function base(u: string): string {
  var s = u.trim();
  if (!/^https?:\/\//i.test(s)) s = "http://" + s;
  return s.replace(/\/(player_api|get)\.php.*$/i, "").replace(/\/+$/, "");
}

/** Accepts what people really paste: an Xtream link in the M3U field becomes an Xtream source. */
export function normalize(s: Source): Source {
  var m = /^(https?:\/\/[^/]+)\/get\.php\?(.*)$/i.exec(s.url.trim());
  if (s.type === "m3u" && m) {
    var u = /(?:^|&)username=([^&]*)/.exec(m[2]);
    var p = /(?:^|&)password=([^&]*)/.exec(m[2]);
    if (u && p) return { id: s.id, type: "xtream", name: s.name, url: m[1], username: decodeURIComponent(u[1]), password: decodeURIComponent(p[1]), epgUrl: s.epgUrl };
  }
  var out: Source = JSON.parse(JSON.stringify(s));
  out.url = s.type === "xtream" ? base(s.url) : /^https?:\/\//i.test(s.url.trim()) || s.type === "file" ? s.url.trim() : "http://" + s.url.trim();
  if (out.mac) out.mac = out.mac.trim().toUpperCase().replace(/-/g, ":");
  return out;
}

export function auth(s: Source) { return { base: base(s.url), username: s.username || "", password: s.password || "" }; }

export function fromM3u(text: string): Catalog {
  if (!/#EXTM3U|#EXTINF/.test(text.slice(0, 20000))) throw new NetError("not_playlist");
  var pl = parseM3u(text);
  var seen: { [k: string]: boolean } = {};
  var groups: Group[] = [];
  var none = L("Без группы", "No group", "Ohne Gruppe");
  var channels = pl.channels.map(function (c, i): Channel {
    var g = c.group || none;
    if (!seen["g" + g]) { seen["g" + g] = true; groups.push({ id: g, name: g }); }
    return {
      id: c.tvgId || c.url, name: c.name.trim(), num: c.tvgChno || String(i + 1), group: g, url: c.url, logo: c.tvgLogo, epg: c.tvgId || c.tvgName,
      arch: c.catchup ? parseInt(c.extras["catchup-days"] || c.extras["tvg-rec"] || c.extras["timeshift"] || "3", 10) || 3 : 0, cu: c.catchup, cuSrc: c.extras["catchup-source"] || "",
      cuFix: parseFloat(c.extras["catchup-correction"]) || 0
    };
  });
  if (!channels.length) throw new NetError("empty");
  return { channels: channels, groups: groups, epgUrl: pl.epgUrl.split(",")[0], at: Date.now() };
}

async function fetchLive(s: Source): Promise<Catalog> {
  if (s.type === "m3u") return fromM3u(await (await open(s.url)).text());
  if (s.type === "file") throw new NetError("empty");
  if (s.type === "xtream") {
    var a = auth(s);
    var info = await getJson(xtreamApi(a));
    if (!info || !info.user_info || String(info.user_info.auth) === "0") throw new NetError("auth");
    var two = await Promise.all([getJson(xtreamApi(a, "get_live_categories")), getJson(xtreamApi(a, "get_live_streams"))]);
    var list = Array.isArray(two[1]) ? two[1] : [];
    var ch = list.map(function (x: any, i: number): Channel {
      return {
        id: str(x.stream_id), name: str(x.name), num: str(x.num || i + 1), group: str(x.category_id), url: xtreamLiveUrl(a, str(x.stream_id), "ts"),
        logo: str(x.stream_icon), epg: str(x.epg_channel_id), arch: String(x.tv_archive) === "1" ? parseInt(x.tv_archive_duration, 10) || 3 : 0
      };
    });
    if (!ch.length) throw new NetError("empty");
    return { channels: ch, groups: cats(two[0]), epgUrl: "", at: Date.now() };
  }
  return portal.live(s);
}

/** Channels of a source: memory, then the saved copy, then the network. */
export async function live(s: Source, fresh?: boolean): Promise<Catalog> {
  var k = "live:" + s.id;
  if (!fresh && mem[k]) { renew(s, mem[k]); return mem[k]; }
  if (isDemo() && s.id === "demo") return mem[k] = demoCatalog();
  if (!fresh) {
    var saved = await dbGet(k);
    if (saved && saved.channels) {
      // lists saved by an earlier version still carry the portal's HTML
      if (s.type === "stalker") saved.channels.concat(saved.groups || []).forEach(function (c: any) { c.name = portal.bare(c.name); });
      mem[k] = saved;
      renew(s, saved);
      return saved;
    }
  }
  var c = await fetchLive(s);
  put(s.id, c);
  return c;
}
export function put(id: string, c: Catalog): void { mem["live:" + id] = c; dbSet("live:" + id, c); poke(); }

var renewed: { [id: string]: number } = {};
/** Shown at once, renewed quietly for the next screen: after a day, or as the site's setting says. */
function renew(s: Source, have: Catalog): void {
  var set = S.srcSet && S.srcSet[s.id];
  if (s.type === "file" || (isDemo() && s.id === "demo") || Date.now() - (renewed[s.id] || 0) < 1800000 || !stale(set && set.playlist, have.at, 86400000)) return;
  renewed[s.id] = Date.now();
  var go = function (): void {
    if (busyNow()) { setTimeout(go, 60000); return; }
    fetchLive(s).then(function (c) { put(s.id, c); }, function () { /* the saved list stays */ });
  };
  setTimeout(go, 12000);
}
export function cached(id: string): Catalog | null { return mem["live:" + id] || null; }

export async function vod(s: Source, series: boolean, fresh?: boolean): Promise<VodList> {
  var k = (series ? "series:" : "vod:") + s.id;
  if (!fresh && mem[k]) return mem[k];
  if (isDemo() && s.id === "demo") return mem[k] = demoVod(series);
  if (!fresh) {
    var saved = await dbGet(k);
    if (saved && saved.items) {
      if (saved.inFilms) { portal.showsAmongFilms(s.id, true); if (Date.now() - (saved.at || 0) > 86400000) stalkerShows(s).then(null, function () { /* the saved list stays */ }); }
      mem[k] = saved; return saved;
    }
  }
  var out: VodList = { groups: [], items: [] };
  if (s.type === "xtream") {
    var a = auth(s);
    var two = await Promise.all([getJson(xtreamApi(a, series ? "get_series_categories" : "get_vod_categories")), getJson(xtreamApi(a, series ? "get_series" : "get_vod_streams"))]);
    out.groups = cats(two[0]);
    out.items = (Array.isArray(two[1]) ? two[1] : []).map(function (x: any): Vod {
      return {
        id: str(series ? x.series_id : x.stream_id), name: str(x.name), group: str(x.category_id), img: str(x.cover || x.stream_icon),
        year: str(x.year || x.releaseDate || x.release_date).slice(0, 4), rating: str(x.rating), plot: str(x.plot), genre: str(x.genre), cast: str(x.cast), series: series,
        url: series ? "" : xtreamVodUrl(a, str(x.stream_id), str(x.container_extension) || "mp4")
      };
    });
  } else if (s.type === "stalker") {
    if (series) return stalkerShows(s);
    out = { groups: await portal.vodGroups(s, false), items: [], paged: true };
  }
  mem[k] = out;
  if (!out.paged) dbSet(k, out);
  return out;
}

/** The portal's series section; without one, the film categories that hold shows. Kept for a day: asking takes a while. */
async function stalkerShows(s: Source): Promise<VodList> {
  var k = "series:" + s.id, own = await portal.seriesGroups(s);
  portal.showsAmongFilms(s.id, !own);
  if (own) { dbDel(k); return mem[k] = { groups: own, items: [], paged: true }; }
  var found = await portal.showGroups(s);
  var out: VodList = { groups: found.groups, items: [], paged: true, inFilms: true, at: Date.now() };
  if (found.complete) dbSet(k, out);
  return mem[k] = out;
}

export async function details(s: Source, v: Vod): Promise<Vod> {
  if (s.type !== "xtream" || v.series || v.plot) return v;
  var j = await getJson(xtreamApi(auth(s), "get_vod_info", "&vod_id=" + encodeURIComponent(v.id)));
  var i = (j && j.info) || {};
  v.plot = str(i.plot || i.description); v.genre = str(i.genre) || v.genre; v.cast = str(i.cast || i.actors) || v.cast;
  v.year = v.year || str(i.releasedate || i.release_date).slice(0, 4); v.img = v.img || str(i.movie_image);
  return v;
}

export async function episodes(s: Source, v: Vod): Promise<Episode[]> {
  if (isDemo() && s.id === "demo") return [1, 2, 3, 4, 5, 6].map(function (n) { return { id: v.id + "e" + n, name: "Серия " + n, season: n > 3 ? 2 : 1, num: n > 3 ? n - 3 : n, url: "/tv/none.mp4" }; });
  if (s.type === "stalker") return portal.episodes(s, v);
  var a = auth(s);
  var j = await getJson(xtreamApi(a, "get_series_info", "&series_id=" + encodeURIComponent(v.id)));
  if (j && j.info && !v.plot) v.plot = str(j.info.plot);
  var out: Episode[] = [];
  var eps = (j && j.episodes) || {};
  for (var season in eps) {
    (Array.isArray(eps[season]) ? eps[season] : []).forEach(function (e: any) {
      out.push({ id: str(e.id), name: str(e.title), season: parseInt(e.season || season, 10) || 1, num: parseInt(e.episode_num, 10) || 0, url: xtreamSeriesUrl(a, str(e.id), str(e.container_extension) || "mp4"), plot: str(e.info && e.info.plot) });
    });
  }
  return out.sort(function (x, y) { return x.season - y.season || x.num - y.num; });
}

export function forget(id: string): void {
  ["live:", "vod:", "series:"].forEach(function (p) { delete mem[p + id]; dbDel(p + id); });
}
export function forgetAll(): void { mem = {}; }
