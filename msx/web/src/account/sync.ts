import { apiCall, AccountApiError } from "./api";
import { decryptSecret, encryptSecret, unb64u } from "./crypto";
import { fromRecord, toRecord, LocalSource } from "./records";
import { FavItem, mergeFavorites } from "./favorites";

export interface SyncSide {
  id: string;
  rev: number;
  updatedAt: number;
  deleted?: boolean;
  payload: any;
}

export async function pullSync(token: string): Promise<any[]> {
  var cursor = 0;
  var out: any[] = [];
  for (var n = 0; n < 100; n++) {
    var r = await apiCall("GET", "/v1/sync?cursor=" + cursor + "&limit=500", null, token);
    var arr = r && r.records ? r.records : [];
    for (var i = 0; i < arr.length; i++) out.push(arr[i]);
    cursor = r && r.cursor ? r.cursor : cursor;
    if (!r || !r.more) break;
  }
  return out;
}

export async function applyRemoteSources(records: any[], dataKeyB64: string | null, local: LocalSource[]): Promise<LocalSource[]> {
  var byId: { [id: string]: LocalSource } = {};
  var i: number;
  for (i = 0; i < local.length; i++) byId[local[i].id] = local[i];
  var dk = dataKeyB64 ? unb64u(dataKeyB64) : null;
  for (i = 0; i < records.length; i++) {
    var r = records[i];
    if (!r || r.kind !== "source") continue;
    if (r.deleted) {
      delete byId[r.id];
      continue;
    }
    var secret: any = null;
    if (r.secret && dk) {
      try { secret = JSON.parse(await decryptSecret(dk, r.secret)); } catch (e) { secret = null; }
    }
    var src = fromRecord(r.data || {}, secret, byId[r.id]);
    if (src) {
      src.id = r.id;
      byId[r.id] = src;
    }
  }
  var out: LocalSource[] = [];
  for (var id in byId) if (Object.prototype.hasOwnProperty.call(byId, id)) out.push(byId[id]);
  return out;
}

export async function pushSources(token: string, profileId: string, sources: LocalSource[], dataKeyB64: string | null): Promise<void> {
  var dk = dataKeyB64 ? unb64u(dataKeyB64) : null;
  var changes: any[] = [];
  for (var i = 0; i < sources.length; i++) {
    var rec = toRecord(sources[i]);
    if (!rec) continue;
    var change: any = { id: sources[i].id, profileId: profileId, kind: "source", data: rec.data, baseRev: 0 };
    var hasSecret = !!(rec.secret.url || rec.secret.username || rec.secret.password || rec.secret.mac);
    if (hasSecret && !dk) continue;
    if (hasSecret && dk) change.secret = await encryptSecret(dk, JSON.stringify(rec.secret));
    changes.push(change);
  }
  if (!changes.length) return;
  await apiCall("POST", "/v1/sync", { changes: changes }, token);
}

export async function syncAccount(token: string, profileId: string, sources: LocalSource[], favorites: FavItem[], dataKeyB64: string | null): Promise<{ sources: LocalSource[]; favorites: FavItem[] }> {
  try {
    var records = await pullSync(token);
    var nextSources = await applyRemoteSources(records, dataKeyB64, sources);
    var remoteFav: FavItem[] = [];
    for (var i = 0; i < records.length; i++) {
      if (records[i] && records[i].kind === "favorite" && records[i].data) {
        remoteFav.push({
          t: records[i].data.t || "LIVE",
          name: records[i].data.name || "",
          at: records[i].updatedAt || Date.now(),
          rid: records[i].data.rid,
          srid: records[i].data.source
        });
      }
    }
    await pushSources(token, profileId, nextSources, dataKeyB64);
    return { sources: nextSources, favorites: mergeFavorites(favorites, remoteFav) };
  } catch (e) {
    if (e instanceof AccountApiError && e.status === 401) throw e;
    return { sources: sources, favorites: favorites };
  }
}

export function mergeRecords(local: SyncSide[], remote: SyncSide[]): { merged: SyncSide[]; conflicts: string[] } {
  var map: { [id: string]: SyncSide } = {};
  var conflicts: string[] = [];
  var i: number;
  for (i = 0; i < local.length; i++) map[local[i].id] = local[i];
  for (i = 0; i < remote.length; i++) {
    var r = remote[i];
    var l = map[r.id];
    if (!l) { map[r.id] = r; continue; }
    if (l.rev === r.rev) continue;
    if (r.rev > l.rev) map[r.id] = r;
    else if (l.rev > r.rev) { /* keep local */ }
    else {
      conflicts.push(r.id);
      map[r.id] = r.updatedAt >= l.updatedAt ? r : l;
    }
  }
  var merged: SyncSide[] = [];
  for (var id in map) if (Object.prototype.hasOwnProperty.call(map, id)) merged.push(map[id]);
  return { merged: merged, conflicts: conflicts };
}
