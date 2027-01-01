import { S, save, Source, Fav, Profile, SourceSettings } from "../app/state";
import { apiCall, AccountApiError } from "./api";
import { b64u, unb64u, decryptSecret, newDeviceKeys, unlockWithPassword, unwrapOnDevice } from "./crypto";
import { fromRecord } from "./records";
import { dropTicket } from "../data/net";
import { PLAYLIST_VALUE, EPG_VALUE } from "../data/refresh";
import { heardRecords, forgetRecords } from "./reports";
import { L } from "../app/i18n";

// scope "tv" (SYNC_API §18): this screen only reads the account
var DEVICE = { name: "Smart TV (MSX)", kind: "tv" };

export async function login(user: string, password: string): Promise<void> {
  var r = await apiCall("POST", "/v1/auth/login", { login: user.trim().toLowerCase(), password: password, device: DEVICE, scope: "tv" });
  var dk: string | null = null;
  if (r.keys) {
    try { dk = b64u(await unlockWithPassword(r.keys.keySalt, r.keys.wrappedByPassword, password)); } catch (e) { dk = null; }
  }
  signedIn(r, dk);
  await sync();
}

function signedIn(r: any, dk: string | null): void {
  S.token = r.token;
  S.login = (r.account && r.account.login) || "";
  S.dataKey = dk;
  S.welcomed = true;
  dropTicket();
  save();
}

export interface Pairing { code: string; url: string; until: number; pollToken: string; priv: any }

export async function startPairing(): Promise<Pairing> {
  var k = await newDeviceKeys();
  var r = await apiCall("POST", "/v1/pair/start", { device: DEVICE, devicePub: k.pub, scope: "tv" });
  return { code: r.code, url: r.url, until: Date.now() + (r.expiresIn || 600) * 1000, pollToken: r.pollToken, priv: k.priv };
}

export async function pollPairing(p: Pairing): Promise<string> {
  var r = await apiCall("POST", "/v1/pair/poll", { pollToken: p.pollToken });
  if (r.status !== "ok") return r.status;
  var dk: string | null = null;
  if (r.keys && r.keys.wrappedForDevice) {
    try { dk = b64u(await unwrapOnDevice(p.priv, r.keys.wrappedForDevice)); } catch (e) { dk = null; }
  }
  signedIn(r, dk);
  if (r.profileId) S.profileId = r.profileId; // sync() drops it if there is no such profile
  await sync();
  return "ok";
}

/** Which sources each sub-profile was given (SYNC_API §16). */
export function readPicks(records: any[]): { [profileId: string]: string[] } {
  var picks: { [profileId: string]: string[] } = {};
  records.forEach(function (r: any) {
    if (r && r.kind === "profile_sources" && !r.deleted) picks[r.profileId] = (r.data && r.data.sources) || [];
  });
  return picks;
}

/** How each playlist is to be renewed, as chosen on the site (SYNC_API §17). Unknown values are left alone. */
export function readSettings(records: any[]): { [sourceId: string]: SourceSettings } {
  var out: { [sourceId: string]: SourceSettings } = {};
  records.forEach(function (r: any) {
    if (!r || r.kind !== "source_settings" || r.deleted || !r.data || !r.data.source) return;
    var one: SourceSettings = {};
    if (PLAYLIST_VALUE.test(r.data.playlistRefresh || "")) one.playlist = r.data.playlistRefresh;
    if (EPG_VALUE.test(r.data.epgRefresh || "")) one.epg = r.data.epgRefresh;
    out[r.data.source] = one;
  });
  return out;
}

export async function readRecords(records: any[], dataKey: string | null, old: Source[]): Promise<{ sources: Source[]; favs: Fav[] }> {
  var dk = dataKey ? unb64u(dataKey) : null;
  var sources: Source[] = [];
  var favs: Fav[] = [];
  for (var i = 0; i < records.length; i++) {
    var r = records[i];
    if (!r || r.deleted) continue;
    if (r.kind === "source") {
      var secret: any = null;
      if (r.secret && dk) { try { secret = JSON.parse(await decryptSecret(dk, r.secret)); } catch (e) { secret = null; } }
      var data = r.data || {};
      var s: any = fromRecord(data, secret);
      var locked = !!r.secret && !secret;
      if (!s && locked) s = { type: data.type, name: data.name || L("Плейлист", "Playlist", "Playlist"), url: data.url || "" };
      if (!s) continue;
      s.id = r.id; s.cloud = true; s.profileId = r.profileId; s.locked = locked;
      sources.push(s);
    } else if (r.kind === "favorite" && r.data && r.data.items) {
      r.data.items.forEach(function (it: any) {
        if (it.t === "EPISODE") return;
        favs.push({ src: r.data.source, t: it.t, rid: String(it.rid || ""), name: it.name || "", cloud: true, pid: r.profileId });
      });
    }
  }
  return { sources: old.filter(function (x) { return !x.cloud; }).concat(sources), favs: favs };
}

/**
 * Reads the account: profiles, playlists, favourites. What is added on the TV stays on the TV, so a mistake here
 * can never damage the account; the only thing written back is the report about a playlist (reports.ts).
 */
export async function sync(): Promise<void> {
  if (!S.token) return;
  var token = S.token;
  var profiles = await apiCall("GET", "/v1/profiles", null, token);
  var records: any[] = [];
  var cursor = 0;
  for (var n = 0; n < 100; n++) {
    var r = await apiCall("GET", "/v1/sync?cursor=" + cursor + "&limit=500", null, token);
    records = records.concat(r.records || []);
    cursor = r.cursor || cursor;
    if (!r.more) break;
  }
  var got = await readRecords(records, S.dataKey, S.sources);
  if (S.token !== token) return;
  S.profiles = (profiles || []).map(function (p: any): Profile { return { id: p.id, name: p.name || L("Профиль", "Profile", "Profil"), isMain: !!p.isMain, shareSources: !!p.shareSources }; });
  if (!S.profiles.some(function (p) { return p.id === S.profileId; })) S.profileId = S.profiles.length === 1 ? S.profiles[0].id : null;
  S.sources = got.sources;
  S.favs = S.favs.filter(function (f) { return !f.cloud; }).concat(got.favs);
  S.picks = readPicks(records);
  S.srcSet = readSettings(records);
  save();
  heardRecords(records);
}

export async function logout(): Promise<void> {
  var t = S.token;
  dropTicket();
  forgetRecords();
  if (t) { try { await apiCall("POST", "/v1/auth/logout", {}, t); } catch (e) { /* the session simply expires */ } }
}

export { AccountApiError };
