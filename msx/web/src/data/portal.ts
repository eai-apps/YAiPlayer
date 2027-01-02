// Stalker/Ministra portal, same request order as the Android client: handshake → (do_auth) → get_profile.
import { Source } from "../app/state";
import { portalCall, guideCall, NetError } from "./net";
import { Prog, plain } from "./guide-cut";
import { Catalog, Channel, Episode, Group, Vod } from "./catalog";

interface Session { api: string; token: string }
var sessions: { [id: string]: Promise<Session> } = {};

export function candidates(input: string): string[] {
  var t = input.trim().replace(/\/+$/, "");
  if (/\.php$/i.test(t)) return [t].concat(candidates(t.replace(/\/[^/]*$/, "")).filter(function (x) { return x !== t; }));
  var root = t.replace(/\/c$/i, "").replace(/\/+$/, "");
  return [root + "/portal.php", root + "/stalker_portal/server/load.php", root + "/server/load.php"];
}

async function start(s: Source): Promise<Session> {
  var last: any = null;
  var list = candidates(s.url);
  for (var i = 0; i < list.length; i++) {
    try {
      var h = await portalCall(list[i], s.mac || "", null, { type: "stb", action: "handshake", token: "" });
      if (!h.js || !h.js.token) throw new NetError("portal_answer");
      var ses: Session = { api: h.api, token: h.js.token };
      if (s.username) {
        try { await portalCall(ses.api, s.mac || "", ses.token, { type: "stb", action: "do_auth", login: s.username, password: s.password || "", device_id: s.deviceId || "", device_id2: s.deviceId2 || "" }); }
        catch (e) { /* the plain MAC login may still work */ }
      }
      var p: any = { type: "stb", action: "get_profile", hd: 1, auth_second_step: s.serial || s.deviceId ? 1 : 0 };
      if (s.serial) p.sn = s.serial;
      if (s.deviceId) p.device_id = s.deviceId;
      if (s.deviceId2) p.device_id2 = s.deviceId2;
      if (s.signature) p.signature = s.signature;
      var prof = await portalCall(ses.api, s.mac || "", ses.token, p);
      if (!prof.js || (!prof.js.id && (prof.js.msg || prof.js.block_msg))) throw new NetError("portal_refused");
      return ses;
    } catch (e) {
      last = e;
      if ((e as any).netCode === "need_login" || (e as any).netCode === "ticket" || (e as any).netCode === "portal_refused") throw e;
    }
  }
  throw last;
}

/** soft: "false" is an answer of its own (a portal without that section), not a lost session. */
async function call(s: Source, params: any, again?: boolean, soft?: boolean): Promise<any> {
  if (!sessions[s.id]) sessions[s.id] = start(s);
  var ses: Session;
  try { ses = await sessions[s.id]; } catch (e) { delete sessions[s.id]; throw e; }
  try {
    var r = await portalCall(ses.api, s.mac || "", ses.token, params);
    if (soft && r.js === false) return null;
    if (r.js === null || r.js === false) throw new NetError("portal_refused");
    return r.js;
  } catch (e) {
    delete sessions[s.id];
    if (again || (e as any).netCode === "ticket") throw e;
    return call(s, params, true, soft);
  }
}
export function reset(id: string): void { delete sessions[id]; }

function str(v: any): string { return v === null || v === undefined ? "" : String(v); }
/** Some portals colour parts of a name with HTML ("Name <span style=color:lime>HD</span>"): only the words are shown. */
export function bare(name: string): string {
  if (name.indexOf("<") < 0 && name.indexOf("&") < 0) return name;
  return name.replace(/<\/?(span|font|b|i|u|em|strong|sup|sub|br)\b[^<>]*(>|$)/gi, " ").replace(/<\/?(s|sp|spa)?$/i, "").replace(/&nbsp;/g, " ").replace(/&amp;/g, "&").replace(/\s+/g, " ").trim();
}
function groups(js: any): Group[] {
  return (Array.isArray(js) ? js : []).filter(function (g: any) { return str(g.id) !== "*"; }).map(function (g: any) { return { id: str(g.id), name: bare(str(g.title)) }; });
}
function origin(s: Source): string { var m = /^https?:\/\/[^/]+/i.exec(s.url); return m ? m[0] : ""; }
/** Channel logos: Ministra often names only the file in its logo folder (the same rule as in the Android app). */
export function logoUrl(portal: string, u: any): string {
  var v = str(u).trim();
  if (!v || v === "0" || /^(https?:)?\/\//i.test(v)) return v.charAt(0) === "/" ? "http:" + v : v === "0" ? "" : v;
  var base = portal.trim().replace(/[?#].*$/, "").replace(/\/+$/, ""), m = /^https?:\/\/[^/]+/i.exec(base);
  if (v.charAt(0) === "/") return m ? m[0] + v : "";
  var root = base.replace(/\/c(\/[^/]*\.(php|html))?$/i, "");
  return v.indexOf("/") >= 0 ? root + "/" + v : root + "/misc/logos/320/" + v;
}
function img(s: Source, u: any): string {
  var v = str(u);
  if (!v || /^https?:/.test(v)) return v;
  return v.charAt(0) === "/" ? origin(s) + v : "";
}
export function strip(cmd: string): string { return cmd.trim().replace(/^(ffmpeg|ffrt\d*|auto|mpegts)\s+/i, "").trim(); }

/** Ministra counts the archive in hours (72), some panels in days (3). Nothing said: three days. */
export function archDays(v: any): number { var n = parseInt(String(v), 10) || 0; return n <= 0 ? 3 : n < 24 ? n : Math.floor(n / 24); }

export async function live(s: Source): Promise<Catalog> {
  var g = groups(await call(s, { type: "itv", action: "get_genres" }));
  var js = await call(s, { type: "itv", action: "get_all_channels" });
  var rows = Array.isArray(js) ? js : (js && js.data) || [];
  var ch = rows.map(function (x: any, i: number): Channel {
    return {
      id: str(x.id), name: bare(str(x.name)), num: str(x.number || i + 1), group: str(x.tv_genre_id), url: "", cmd: str(x.cmd), logo: logoUrl(s.url, x.logo), epg: str(x.xmltv_id),
      arch: [x.enable_tv_archive, x.archive, x.tv_archive].some(function (v) { return Number(v) > 0; }) ? archDays(x.tv_archive_duration) : 0
    };
  }).filter(function (c: Channel) { return !!c.name; });
  if (!ch.length) throw new NetError("empty");
  return { channels: ch, groups: g, epgUrl: "", at: Date.now() };
}

async function create(s: Source, type: string, cmd: string, ep?: number): Promise<string> {
  var p: any = { type: type, action: "create_link", cmd: cmd, forced_storage: 0, disable_ad: 0 };
  if (ep) p.series = ep;
  var js = await call(s, p), c = js && (js.cmd || js.url);
  if (!c) throw new NetError("portal_empty");
  return strip(str(c));
}
/** Some portals answer with only the tail of the address ("?token=…"); the rest is the film's own cmd. As StreamUrlResolver.kt. */
export function complete(got: string, stored: string): string {
  if (got.indexOf("://") > 0) return got;
  var o = /^(https?:\/\/[^\/?#]+)/i.exec(stored);
  if (!o) return got;
  if (got.charAt(0) === "?") return stored.split(/[?#]/)[0] + got;
  if (got.charAt(0) === "&") return stored.split("#")[0] + (stored.indexOf("?") > 0 ? got : "?" + got.slice(1));
  return got.charAt(0) === "/" ? o[1] + got : got;
}
/** A season kept as one address of its first episode: S02E01.mkv → S02E05.mkv. */
export function pinEpisode(url: string, ep: number): string {
  var q = url.search(/[?#]/), path = q < 0 ? url : url.slice(0, q), cut = path.lastIndexOf("/") + 1;
  return path.slice(0, cut) + path.slice(cut).replace(/(s\d{1,3}[ ._-]?e)(\d{1,4})/i, function (_m, a, d) { var n = String(ep); while (n.length < d.length) n = "0" + n; return a + n; }) + (q < 0 ? "" : url.slice(q));
}
/** A channel command that is already the stream: a real host with any path but the portal's own «…/ch/<number>» (п.469). */
export function directPlay(url: string): boolean {
  var m = /^https?:\/\/([^\/?#]+)([^?#]*)(\?[^#]*)?/i.exec(url);
  if (!m || /^(localhost|127\.0\.0\.1)(:\d+)?$/i.test(m[1].replace(/^.*@/, ""))) return false;
  if ((m[3] && m[3].length > 1) || m[2].indexOf(".") >= 0) return true;
  var parts = m[2].split("/").filter(Boolean), n = parts.length;
  return n > 0 && !(n >= 2 && parts[n - 2].toLowerCase() === "ch" && /^\d/.test(parts[n - 1]));
}
/** Season and episode from a portal code, 1000000 + season * 1000 + episode; null for a plain number (п.444). */
export function splitCode(code: number): { season: number; num: number } | null {
  if (code <= 1000000 || code >= 2000000) return null;
  var season = Math.floor((code - 1000000) / 1000), num = code % 1000;
  return season >= 1 && num >= 1 ? { season: season, num: num } : null;
}
/** The address to play. A channel's ready address is used as it is; a film always asks the portal, which adds its short-lived token. */
export async function link(s: Source, cmd: string, type: string, ep?: number): Promise<string> {
  var media = /^media:([^:]+):(\d+):(.*)$/.exec(cmd);
  if (media) return mediaLink(s, media[1], +media[2], media[3]);
  var plainUrl = strip(cmd), ready = /^https?:\/\//i.test(plainUrl) && !/localhost|127\.0\.0\.1/.test(plainUrl);
  if (type === "itv" && directPlay(plainUrl)) return plainUrl;
  var tree = /^tree:([^:]+):([^:]+):([^:]+)$/.exec(cmd);
  if (tree) {
    var f = await call(s, { type: "vod", action: "get_ordered_list", movie_id: tree[1], season_id: tree[2], episode_id: tree[3], p: 1 });
    var file = ((f && f.data) || []).filter(function (x: any) { return x.cmd; })[0];
    if (!file) throw new NetError("portal_empty");
    return create(s, type, str(file.cmd));
  }
  try {
    var got = complete(await create(s, type, cmd, ep), plainUrl);
    return ep ? pinEpisode(got, ep) : got;
  } catch (e) {
    if (type === "vod" && !ep && ready && (e as any).netCode !== "need_login" && (e as any).netCode !== "ticket") return plainUrl;
    throw e;
  }
}
/** An episode listed on the show's own film record: the portal answers only to /media/<id>.mpg with the episode code. */
async function mediaLink(s: Source, movie: string, code: number, cmd: string): Promise<string> {
  var direct = strip(cmd), plain = !splitCode(code);
  var mint = async function (c: string): Promise<string> {
    var got = complete(await create(s, "vod", c, code), direct);
    return plain ? pinEpisode(got, code) : got;
  };
  try { return await mint("/media/" + movie + ".mpg"); }
  catch (e) { if (!plain) throw e; return mint(cmd); }
}
/** A recorded programme. Its number comes from the portal's own day table; without one the old form of the address is tried. */
export async function archive(s: Source, ch: string, p: Prog): Promise<string> {
  var id = p.id || "";
  if (!id) try {
    var day = await table(s, ch, [ymd(p.a)]), best = day.filter(function (x) { return p.a >= x.a && p.a < x.b; })[0];
    if (!best) best = day.sort(function (x, y) { return Math.abs(x.a - p.a) - Math.abs(y.a - p.a); })[0];
    if (best && Math.abs(best.a - p.a) < 900000 + (best.b - best.a)) id = best.id || "";
  } catch (e) { id = ""; }
  var old = "auto /media/" + ch + "_" + Math.floor(p.a / 1000) + "_" + Math.max(60, Math.floor((p.b - p.a) / 1000)) + ".mpg";
  if (!id) return create(s, "tv_archive", old);
  try { return await create(s, "tv_archive", "auto /media/" + id + ".mpg"); }
  catch (e) { return create(s, "tv_archive", old); }
}

/** Portals that list their shows among the films (п.444). */
var inFilms: { [id: string]: boolean } = {};
export function showsAmongFilms(id: string, yes: boolean): void { inFilms[id] = yes; }

export async function vodGroups(s: Source, series: boolean): Promise<Group[]> {
  return groups(await call(s, { type: series ? "series" : "vod", action: "get_categories" }));
}
/** The series section, or null when the portal has none and answers "false". */
export async function seriesGroups(s: Source): Promise<Group[] | null> {
  var js = await call(s, { type: "series", action: "get_categories" }, false, true);
  return Array.isArray(js) ? groups(js) : null;
}
/** Film categories whose first page is at least half shows. complete: every category answered. */
export async function showGroups(s: Source): Promise<{ groups: Group[]; complete: boolean }> {
  var all = await vodGroups(s, false), keep: boolean[] = [], next = 0, failed = 0, last: any = null;
  var one = async function (): Promise<void> {
    while (next < all.length) {
      var i = next++;
      try {
        var js = await call(s, { type: "vod", action: "get_ordered_list", category: all[i].id, sortby: "added", p: 1 });
        var rows: any[] = (js && js.data) || [];
        keep[i] = rows.length > 0 && rows.filter(isShow).length * 2 >= rows.length;
      } catch (e) { failed++; last = e; }
    }
  };
  await Promise.all([one(), one(), one()]);
  if (all.length && failed === all.length) throw last;
  return { groups: all.filter(function (_g, i) { return keep[i]; }), complete: !failed };
}
var TAG = /\[S(\d{1,3})(?:E\d{1,4})?\]/i;
function flag(v: any): boolean { return v === true || Number(v) > 0 || v === "true"; }
function eps(x: any): number[] { return (Array.isArray(x.series) ? x.series : []).map(Number).filter(function (n: number) { return n > 0; }); }
function isShow(x: any): boolean { return flag(x.is_series) || flag(x.has_seasons) || eps(x).length > 0 || TAG.test(str(x.name)); }

export async function vodPage(s: Source, series: boolean, group: string, page: number, search?: string): Promise<{ items: Vod[]; more: boolean; page: number }> {
  var film = !series || !!inFilms[s.id], shows = series && film;
  for (var tries = 1; ; tries++, page++) {
    var p: any = { type: film ? "vod" : "series", action: "get_ordered_list", category: group || "*", sortby: "added", p: page };
    if (search) p.search = search;
    var js = await call(s, p);
    var rows: any[] = (js && js.data) || [];
    var per = Number(js && js.max_page_items) || rows.length || 14;
    var more = rows.length > 0 && page * per < Number((js && js.total_items) || 0);
    var found = shows ? rows.filter(isShow) : rows;
    // a page with films only would leave the grid with nothing to scroll to: look on
    if (found.length || !more || tries >= 5) return {
      more: more, page: page,
      items: found.map(function (x: any): Vod {
        return {
          id: str(x.id), name: bare(str(x.name)), group: str(x.category_id || group), img: img(s, x.screenshot_uri || x.poster || x.cover), year: str(x.year).slice(0, 4), rating: str(x.rating_imdb || x.rating_kinopoisk),
          plot: str(x.description), genre: str(x.genres_str), cast: str(x.actors), url: "", cmd: str(x.cmd),
          series: series || isShow(x), eps: eps(x), film: film
        };
      })
    };
  }
}
async function pages(s: Source, p: any, soft?: boolean): Promise<any[]> {
  var out: any[] = [];
  for (var n = 1; n <= 8; n++) {
    p.p = n;
    var js = await call(s, p, false, soft), rows: any[] = (js && js.data) || [];
    out = out.concat(rows);
    var per = Number(js && js.max_page_items) || rows.length;
    if (!rows.length || n * per >= Number((js && js.total_items) || 0)) break;
  }
  return out;
}
/** A portal that ignores movie_id answers with films: those are not seasons, nor episodes (п.447). */
export function isSeasonRow(x: any, movie: string): boolean { return flag(x.is_season) || str(x.video_id) === movie || !!str(x.season_number).trim(); }
export function isEpisodeRow(x: any, season: string): boolean { return flag(x.is_episode) || str(x.season_id) === season || !!str(x.series_number).trim(); }

/** Seasons and episodes. Portals keep them in four different places; asked in the same order as the Android app does. */
export async function episodes(s: Source, v: Vod): Promise<Episode[]> {
  var rows: any[] = [], last: any = null, out: Episode[] = [], fromFilms = false;
  if (!inFilms[s.id]) try { rows = await pages(s, { type: "series", action: "get_ordered_list", movie_id: v.id }, true); } catch (e) { last = e; }
  rows = rows.filter(function (x) { return eps(x).length; });
  if (!rows.length && v.eps && v.eps.length) { rows = [{ id: v.id, name: v.name, cmd: v.cmd, series: v.eps }]; fromFilms = !!v.film; }
  if (!rows.length) try {
    // a portal that ignores movie_id answers with its whole catalogue: only this show's rows count
    rows = (await pages(s, { type: "vod", action: "get_ordered_list", movie_id: v.id })).filter(function (x) { return eps(x).length && (str(x.id) === v.id || str(x.id).indexOf(v.id + ":") === 0); });
    fromFilms = true;
  } catch (e) { last = e; }
  rows.forEach(function (x: any, i: number) {
    var n = parseInt(str(x.season_number) || (TAG.exec(str(x.name)) || [])[1] || (/(?:season|сезон|staffel)\s*(\d{1,3})|^\D*(\d{1,2})\D*$/i.exec(str(x.name)) || []).slice(1).filter(Boolean)[0] || String(i + 1), 10);
    var cmd = str(x.cmd), own = fromFilms && cmd.indexOf("://") > 0, movie = str(x.id).split(":")[0];
    eps(x).forEach(function (e) {
      var code = splitCode(e);
      out.push({ id: str(x.id) + ":" + e, name: "", season: code ? code.season : n || 1, num: code ? code.num : e, url: "", cmd: own || code ? "media:" + movie + ":" + e + ":" + cmd : cmd, ep: e });
    });
  });
  if (!out.length) try {
    var seasons = (await pages(s, { type: "vod", action: "get_ordered_list", movie_id: v.id, season_id: 0, episode_id: 0 })).filter(function (x) { return isSeasonRow(x, v.id); }).slice(0, 30);
    for (var i = 0; i < seasons.length; i++) {
      var no = parseInt(seasons[i].season_number, 10) || i + 1, sid = str(seasons[i].id);
      (await pages(s, { type: "vod", action: "get_ordered_list", movie_id: v.id, season_id: seasons[i].id, episode_id: 0 })).filter(function (x) { return isEpisodeRow(x, sid); }).forEach(function (x: any, k: number) {
        out.push({ id: v.id + ":" + x.id, name: str(x.series_name || ""), season: no, num: parseInt(x.series_number, 10) || k + 1, url: "", cmd: "tree:" + v.id + ":" + sid + ":" + x.id });
      });
    }
  } catch (e) { last = e; }
  if (!out.length && last) throw last;
  return out.sort(function (a, b) { return a.season - b.season || a.num - b.num; });
}

function when(stamp: any, wall: any): number {
  var n = Number(stamp);
  if (n > 0) return n * 1000;
  var m = /^(\d{4})-(\d\d)-(\d\d) (\d\d):(\d\d)/.exec(str(wall));
  return m ? new Date(+m[1], +m[2] - 1, +m[3], +m[4], +m[5]).getTime() : 0;
}
export async function shortEpg(s: Source, ch: string): Promise<Prog[]> {
  var js = await call(s, { type: "itv", action: "get_short_epg", ch_id: ch, size: 10 });
  return (Array.isArray(js) ? js : (js && js.data) || []).map(function (e: any): Prog { return { a: when(e.start_timestamp, e.time), b: when(e.stop_timestamp, e.time_to), t: plain(str(e.name)), d: plain(str(e.descr)) }; });
}
function two(n: number): string { return (n < 10 ? "0" : "") + n; }
function ymd(t: number): string { var d = new Date(t); return d.getFullYear() + "-" + two(d.getMonth() + 1) + "-" + two(d.getDate()); }

/** The portal's table for whole days: the only place with the past, the days ahead and the archive numbers. */
export function days(s: Source, ch: string, back: number, ahead: number): Promise<Prog[]> {
  var l: string[] = [], noon = new Date();
  noon.setHours(12, 0, 0, 0);
  for (var i = -back; i <= ahead; i++) l.push(ymd(noon.getTime() + i * 86400000));
  return table(s, ch, l);
}
async function table(s: Source, ch: string, list: string[]): Promise<Prog[]> {
  if (!sessions[s.id]) await call(s, { type: "itv", action: "get_short_epg", ch_id: ch, size: 1 });
  var ses = await sessions[s.id];
  var rows = await guideCall({ api: ses.api, mac: s.mac || "", token: ses.token, ch: ch, days: list });
  if (!rows) { // no day service on our server: page by page, the nearest days first
    rows = [];
    var near = list.slice().sort(function (x, y) { return Math.abs(Date.parse(x) - Date.now()) - Math.abs(Date.parse(y) - Date.now()); });
    var one = async function (): Promise<void> {
      for (var d = near.shift(); d; d = near.shift()) {
        try { (await pages(s, { type: "epg", action: "get_simple_data_table", ch_id: ch, date: d })).forEach(function (x: any) { rows!.push([x.start_timestamp, x.stop_timestamp, x.name, x.descr, x.id, x.mark_archive, x.time, x.time_to]); }); }
        catch (e) { /* that day is missing */ }
      }
    };
    await Promise.all([one(), one(), one()]);
  }
  return rows.map(function (r: any): Prog { return { a: when(r[0], r[6]), b: when(r[1], r[7]), t: plain(str(r[2])), d: plain(str(r[3])), id: str(r[4]), arch: Number(r[5]) > 0 }; });
}
