import { favoriteRecordId } from "./crypto";

export interface FavItem {
  t: string;
  rid?: string;
  name: string;
  at: number;
  srid?: string;
  sname?: string;
  season?: number;
  ep?: number;
}

export function itemKey(i: FavItem): string {
  return [i.t, i.rid || "", i.name || "", i.srid || "", i.sname || "", String(i.season || ""), String(i.ep || "")].join("\u0001");
}

export function mergeFavorites(local: FavItem[], remote: FavItem[]): FavItem[] {
  var map: { [k: string]: FavItem } = {};
  var i: number;
  for (i = 0; i < local.length; i++) map[itemKey(local[i])] = local[i];
  for (i = 0; i < remote.length; i++) {
    var k = itemKey(remote[i]);
    if (!map[k] || remote[i].at > map[k].at) map[k] = remote[i];
  }
  var out: FavItem[] = [];
  for (var key in map) if (Object.prototype.hasOwnProperty.call(map, key)) out.push(map[key]);
  out.sort(function (a, b) { return b.at - a.at; });
  return out.slice(0, 400);
}

export { favoriteRecordId };
