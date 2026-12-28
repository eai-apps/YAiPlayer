// Tells the cabinet what this TV knows about each account playlist (SYNC_API §17, record source_status).
import { S, Source } from "../app/state";
import { apiCall } from "./api";
import { dbGet, dbSet } from "../data/db";
import { readMeta } from "../data/guide-store";
import { norm } from "../data/guide-cut";
import { busyNow } from "../data/refresh";

export interface Listing { at: number; channels: { name: string; epg?: string }[] }
export interface GuideInfo { at: number; map: { [k: string]: string } }

function copy(o: any): any { var out: any = {}; for (var k in o || {}) out[k] = o[k]; return out; }

/**
 * The record to send, or null when the account already has news at least as fresh. What the TV does not know
 * (films, series, a guide it has not loaded) stays as another device reported it.
 */
export function report(rid: string, device: string, now: number, cat: Listing, guide: GuideInfo | null, old: any, seen: string[] | null): { data: any; names: string[] } | null {
  var list = cat.at > ((old && old.playlistAt) || 0), epg = !!guide && guide.at > ((old && old.epgAt) || 0);
  if (!cat.channels.length || (!list && !epg)) return null;
  var data = copy(old), names = cat.channels.map(function (c) { return c.name.slice(0, 80); });
  data.source = rid; data.device = device; data.at = now;
  if (list) {
    data.playlistAt = cat.at;
    data.channels = cat.channels.length;
    if (seen) {
      var had: { [k: string]: 1 } = {}, fresh: string[] = [];
      seen.forEach(function (n) { had["~" + n] = 1; });
      names.forEach(function (n) { if (!had["~" + n] && fresh.length < 50) { had["~" + n] = 1; fresh.push(n); } });
      if (fresh.length) { data.newChannels = fresh; data.newMovies = []; data.newSeries = []; data.newAt = now; }
    }
  }
  if (epg) {
    var found = 0;
    cat.channels.forEach(function (c) { if ((c.epg && guide!.map[c.epg.toLowerCase()]) || guide!.map["~" + norm(c.name)]) found++; });
    data.epgAt = guide!.at; data.withEpg = found; data.noEpg = cat.channels.length - found;
  }
  return { data: data, names: names };
}

function device(): string {
  var ua = navigator.userAgent;
  return /tizen/i.test(ua) ? "Samsung TV" : /web0s|webos/i.test(ua) ? "LG TV" : "Smart TV (MSX)";
}

/** Records as the last sync brought them; nothing is sent before one. */
var known: { [id: string]: any } | null = null, timer = 0, sending = false;
export function heardRecords(records: any[]): void {
  known = {};
  for (var i = 0; i < records.length; i++) if (records[i] && records[i].kind === "source_status") known[records[i].id] = records[i];
  poke();
}
export function forgetRecords(): void { known = null; clearTimeout(timer); timer = 0; }
/** Something was refreshed: look a bit later, when the screen has settled. */
export function poke(): void { if (known && !timer) timer = window.setTimeout(run, 15000); }

async function run(): Promise<void> {
  timer = 0;
  var token = S.token;
  if (!token || !known) return;
  if (busyNow() || sending) { poke(); return; }
  sending = true;
  try {
    var changes: any[] = [], keep: { [id: string]: { src: string; names: string[] } } = {};
    var list: Source[] = S.sources.filter(function (s) { return !!s.cloud && !s.locked && !!s.profileId; });
    for (var i = 0; i < list.length && changes.length < 50; i++) {
      var s = list[i], id = "st_" + s.id, cat = await dbGet("live:" + s.id);
      if (!cat || !cat.channels || !known) continue;
      var rec = known[id], made = report(s.id, device(), Date.now(), cat, await readMeta(s.id), rec && !rec.deleted ? rec.data : null, (await dbGet("seen:" + s.id)) || null);
      if (!made) continue;
      changes.push({ id: id, profileId: s.profileId, kind: "source_status", baseRev: (rec && rec.rev) || 0, data: made.data });
      keep[id] = { src: s.id, names: made.names };
    }
    if (changes.length && S.token === token && known) {
      var r = await apiCall("POST", "/v1/sync", { changes: changes }, token);
      (r.applied || []).forEach(function (a: any) {
        var k = keep[a.id], sent = changes.filter(function (c) { return c.id === a.id; })[0];
        if (!k || !known) return;
        known[a.id] = { id: a.id, rev: a.rev, data: sent.data };
        dbSet("seen:" + k.src, k.names);
      });
      // Another device wrote meanwhile: its version is taken, ours goes at a later look.
      (r.conflicts || []).forEach(function (c: any) { if (!known) return; if (c.server) known[c.id] = c.server; else delete known[c.id]; });
    }
  } catch (e) { /* no line or refused: the next sync tries again */ }
  sending = false;
}
