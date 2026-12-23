// Stalker/Ministra portal, same request order as the Android client: handshake → (do_auth) → get_profile.
import { Source } from "../app/state";
import { portalCall, NetError } from "./net";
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

async function call(s: Source, params: any, again?: boolean): Promise<any> {
  if (!sessions[s.id]) sessions[s.id] = start(s);
  var ses: Session;
  try { ses = await sessions[s.id]; } catch (e) { delete sessions[s.id]; throw e; }
  try {
    var r = await portalCall(ses.api, s.mac || "", ses.token, params);
    if (r.js === null || r.js === false) throw new NetError("portal_refused");
    return r.js;
  } catch (e) {
    delete sessions[s.id];
    if (again || (e as any).netCode === "ticket") throw e;
    return call(s, params, true);
  }
}
export function reset(id: string): void { delete sessions[id]; }

function str(v: any): string { return v === null || v === undefined ? "" : String(v); }
function groups(js: any): Group[] {
  return (Array.isArray(js) ? js : []).filter(function (g: any) { return str(g.id) !== "*"; }).map(function (g: any) { return { id: str(g.id), name: str(g.title) }; });
}
function origin(s: Source): string { var m = /^https?:\/\/[^/]+/i.exec(s.url); return m ? m[0] : ""; }
function img(s: Source, u: any): string {
  var v = str(u);
  if (!v || /^https?:/.test(v)) return v;
  return v.charAt(0) === "/" ? origin(s) + v : "";
}
export function strip(cmd: string): string { return cmd.trim().replace(/^(ffmpeg|ffrt\d*|auto|mpegts)\s+/i, "").trim(); }

export async function live(s: Source): Promise<Catalog> {
  var g = groups(await call(s, { type: "itv", action: "get_genres" }));
  var js = await call(s, { type: "itv", action: "get_all_channels" });
  var rows = Array.isArray(js) ? js : (js && js.data) || [];
  var ch = rows.map(function (x: any, i: number): Channel {
    return {
      id: str(x.id), name: str(x.name), num: str(x.number || i + 1), group: str(x.tv_genre_id), url: "", cmd: str(x.cmd), logo: img(s, x.logo), epg: str(x.xmltv_id),
      arch: Number(x.enable_tv_archive || x.tv_archive || x.archive) > 0 ? Math.ceil(Number(x.tv_archive_duration || 72) / 24) || 3 : 0
    };
  }).filter(function (c: Channel) { return !!c.name; });
  if (!ch.length) throw new NetError("empty");
  return { channels: ch, groups: g, epgUrl: "", at: Date.now() };
}

/** A ready address inside cmd is played as it is; a placeholder needs create_link (StreamUrlResolver.kt). */
export async function link(s: Source, cmd: string, type: string, ep?: number): Promise<string> {
  var plain = strip(cmd);
  if (type === "itv" && /^https?:\/\//i.test(plain) && plain.indexOf("?") > 0 && !/localhost|127\.0\.0\.1/.test(plain)) return plain;
  var p: any = { type: type, action: "create_link", cmd: cmd, forced_storage: 0, disable_ad: 0 };
  if (ep) p.series = ep;
  var js = await call(s, p);
  if (!js || !js.cmd) throw new NetError("portal_empty");
  return strip(str(js.cmd));
}

export async function vodGroups(s: Source, series: boolean): Promise<Group[]> {
  return groups(await call(s, { type: series ? "series" : "vod", action: "get_categories" }));
}
export async function vodPage(s: Source, series: boolean, group: string, page: number, search?: string): Promise<{ items: Vod[]; more: boolean }> {
  var p: any = { type: series ? "series" : "vod", action: "get_ordered_list", category: group || "*", sortby: "added", p: page };
  if (search) p.search = search;
  var js = await call(s, p);
  var rows: any[] = (js && js.data) || [];
  var per = Number(js && js.max_page_items) || rows.length || 14;
  return {
    more: rows.length > 0 && page * per < Number((js && js.total_items) || 0),
    items: rows.map(function (x: any): Vod {
      return {
        id: str(x.id), name: str(x.name), group: str(x.category_id || group), img: img(s, x.screenshot_uri), year: str(x.year).slice(0, 4), rating: str(x.rating_imdb || x.rating_kinopoisk),
        plot: str(x.description), genre: str(x.genres_str), cast: str(x.actors), url: "", cmd: str(x.cmd), series: series || Number(x.is_series) > 0
      };
    })
  };
}
export async function episodes(s: Source, v: Vod): Promise<Episode[]> {
  var js = await call(s, { type: "series", action: "get_ordered_list", movie_id: v.id, p: 1 });
  var out: Episode[] = [];
  ((js && js.data) || []).forEach(function (x: any, i: number) {
    var n = parseInt((/(\d+)/.exec(str(x.season_number || x.name)) || [])[1] || String(i + 1), 10);
    (Array.isArray(x.series) ? x.series : []).forEach(function (e: any) {
      out.push({ id: str(x.id) + ":" + e, name: "", season: n, num: Number(e), url: "", cmd: str(x.cmd), ep: Number(e) });
    });
  });
  return out.sort(function (a, b) { return a.season - b.season || a.num - b.num; });
}
export async function shortEpg(s: Source, ch: string): Promise<any[]> {
  var js = await call(s, { type: "itv", action: "get_short_epg", ch_id: ch, size: 10 });
  return Array.isArray(js) ? js : (js && js.data) || [];
}
