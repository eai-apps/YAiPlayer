import { apiCall, AccountApiError } from "./api";
import { decryptSecret, unb64u } from "./crypto";
import { fromRecord, LocalSource } from "./records";
import { FavItem } from "./favorites";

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

// Read-only on purpose: the push side does not match the Android client yet (server profile ids, record rev,
// deletions, favorites as one record per profile+source). Writing now could damage a real account.
export async function syncAccount(token: string, _profileId: string, sources: LocalSource[], favorites: FavItem[], dataKeyB64: string | null): Promise<{ sources: LocalSource[]; favorites: FavItem[] }> {
  try {
    var records = await pullSync(token);
    var nextSources = await applyRemoteSources(records, dataKeyB64, sources);
    return { sources: nextSources, favorites: favorites };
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
