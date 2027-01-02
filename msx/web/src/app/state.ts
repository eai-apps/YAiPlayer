import { LocalSource } from "../account/records";
import { Lang } from "./i18n";

export interface Source extends LocalSource { cloud?: boolean; profileId?: string; locked?: boolean }
export interface SourceSettings { playlist?: string; epg?: string }
export interface Profile { id: string; name: string; isMain: boolean; shareSources: boolean }
/** One favourite, same fields as the Android client keeps in the account. */
export interface Fav { src: string; t: string; rid: string; name: string; cloud?: boolean; pid?: string }
export interface Recent { src: string; t: string; rid: string; name: string; url: string; img?: string; at: number; pos?: number; dur?: number; cmd?: string; ep?: number }

export interface Settings {
  lang: Lang | "auto";
  /** The person chose the language here; until then it follows the television. */
  langSet?: boolean;
  player: string;
  external: string;
  buffer: number;
  subSize: number;
  tzShift: number;
  liveFormat: "auto" | "ts" | "m3u8";
  aspect: "contain" | "cover" | "fill";
  effects: "auto" | "full" | "lite";
  scale: number;
  /** Days of the guide behind and ahead. */
  guideBack: number;
  guideAhead: number;
}

export interface State {
  token: string | null;
  login: string | null;
  dataKey: string | null;
  profiles: Profile[];
  profileId: string | null;
  /** Per sub-profile: the source records chosen for it. */
  picks?: { [profileId: string]: string[] };
  /** Per account source: how often the site wants it renewed. */
  srcSet?: { [sourceId: string]: SourceSettings };
  sources: Source[];
  sourceId: string | null;
  favs: Fav[];
  recent: Recent[];
  settings: Settings;
  welcomed: boolean;
}

var KEY = "yai.msx2";

export function defaults(): State {
  return {
    token: null, login: null, dataKey: null, profiles: [], profileId: null, picks: {}, srcSet: {}, sources: [], sourceId: null, favs: [], recent: [],
    settings: { lang: "auto", langSet: false, player: "auto", external: "", buffer: 20, subSize: 100, tzShift: 0, liveFormat: "auto", aspect: "contain", effects: "auto", scale: 100, guideBack: 3, guideAhead: 7 },
    welcomed: false
  };
}

export var S: State = defaults();

export function load(): void {
  try {
    var p = JSON.parse(localStorage.getItem(KEY) || "{}");
    var d: any = defaults();
    for (var k in p) if (k !== "settings" && k in d) d[k] = p[k];
    for (var s in p.settings || {}) if (s in d.settings) d.settings[s] = p.settings[s];
    if (!d.settings.langSet) d.settings.lang = "auto";
    S = d;
  } catch (e) { S = defaults(); }
}

export function save(): void {
  try { localStorage.setItem(KEY, JSON.stringify(S)); } catch (e) { /* storage full or blocked */ }
}

export function signOut(): void {
  var keep = S.settings;
  var local = S.sources.filter(function (x) { return !x.cloud; });
  var favs = S.favs.filter(function (x) { return !x.cloud; });
  S = defaults();
  S.settings = keep;
  S.sources = local;
  S.favs = favs;
  save();
}

/** Sources of the chosen profile; the main profile may share its own (same rule as on Android). */
export function mySources(): Source[] {
  var me: Profile | null = null;
  var main = "";
  S.profiles.forEach(function (p) { if (p.id === S.profileId) me = p; if (p.isMain) main = p.id; });
  return S.sources.filter(function (s) {
    if (!me) return true;
    var mine = me as Profile;
    // Added on this TV: it belongs to the profile it was added in (older ones and strangers to the main one).
    if (!s.cloud) return (S.profiles.some(function (p) { return p.id === s.profileId; }) ? s.profileId : main) === mine.id;
    var pick = !mine.isMain && S.picks ? S.picks[mine.id] : undefined;
    if (s.profileId === mine.id) return true;
    // A chosen source replaces the old «shows the main profile's playlists».
    if (pick) return pick.indexOf(s.id) >= 0;
    return mine.shareSources && s.profileId === main;
  });
}

/** The chosen profile when it is a sub-profile: it stands for one source (owner, 28.12). */
export function subProfile(): Profile | null {
  for (var i = 0; i < S.profiles.length; i++) if (S.profiles[i].id === S.profileId) return S.profiles[i].isMain ? null : S.profiles[i];
  return null;
}

export function curSource(): Source | null {
  var list = mySources();
  for (var i = 0; i < list.length; i++) if (list[i].id === S.sourceId) return list[i];
  // Nothing chosen here yet: the source the profile stands for (picked on the site, else its own), not whatever comes first in the account.
  var picked = (S.picks && S.profileId && S.picks[S.profileId]) || [], best: Source | null = null, rank = 0;
  list.forEach(function (x) {
    var r = x.locked ? 0 : picked.indexOf(x.id) >= 0 ? 3 : x.profileId === S.profileId ? 2 : 1;
    if (r > rank) { rank = r; best = x; }
  });
  return best;
}

function same(f: Fav, src: string, t: string, rid: string, name: string): boolean {
  return f.src === src && f.t === t && (!f.pid || f.pid === S.profileId) && ((!!f.rid && f.rid === rid) || f.name === name);
}
// Asked for every channel of a list, so looked up instead of searched for.
var idx: { [k: string]: 1 } = {}, idxOf: Fav[] | null = null, idxFor: string | null = null, idxN = -1;
export function isFav(src: string, t: string, rid: string, name: string): boolean {
  if (idxOf !== S.favs || idxFor !== S.profileId || idxN !== S.favs.length) {
    idx = {}; idxOf = S.favs; idxFor = S.profileId; idxN = S.favs.length;
    S.favs.forEach(function (f) { if (f.pid && f.pid !== S.profileId) return; if (f.rid) idx[f.src + "|" + f.t + "|r" + f.rid] = 1; idx[f.src + "|" + f.t + "|n" + f.name] = 1; });
  }
  return !!((rid && idx[src + "|" + t + "|r" + rid]) || idx[src + "|" + t + "|n" + name]);
}
export function toggleFav(src: string, t: string, rid: string, name: string): boolean {
  var had = isFav(src, t, rid, name);
  if (had) S.favs = S.favs.filter(function (f) { return !same(f, src, t, rid, name); });
  else S.favs.unshift({ src: src, t: t, rid: rid, name: name });
  save();
  return !had;
}

export function remember(r: Recent): void {
  S.recent = [r].concat(S.recent.filter(function (x) { return !(x.src === r.src && x.t === r.t && x.rid === r.rid); })).slice(0, 40);
  save();
}
export function recentOf(src: string, t: string, rid: string): Recent | null {
  for (var i = 0; i < S.recent.length; i++) if (S.recent[i].src === src && S.recent[i].t === t && S.recent[i].rid === rid) return S.recent[i];
  return null;
}
