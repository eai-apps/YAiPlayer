export interface XtreamAuth {
  base: string;
  username: string;
  password: string;
}

function trimSlash(s: string): string {
  return s.replace(/\/+$/, "");
}

export function xtreamApi(auth: XtreamAuth, action?: string, extra?: string): string {
  var u = trimSlash(auth.base) + "/player_api.php?username=" + encodeURIComponent(auth.username) + "&password=" + encodeURIComponent(auth.password);
  if (action) u += "&action=" + encodeURIComponent(action);
  if (extra) u += extra;
  return u;
}

export function xtreamLiveUrl(auth: XtreamAuth, streamId: string, ext: string): string {
  return trimSlash(auth.base) + "/live/" + encodeURIComponent(auth.username) + "/" + encodeURIComponent(auth.password) + "/" + streamId + "." + (ext || "ts");
}

export function xtreamVodUrl(auth: XtreamAuth, streamId: string, ext: string): string {
  return trimSlash(auth.base) + "/movie/" + encodeURIComponent(auth.username) + "/" + encodeURIComponent(auth.password) + "/" + streamId + "." + (ext || "mp4");
}

export function xtreamSeriesUrl(auth: XtreamAuth, episodeId: string, ext: string): string {
  return trimSlash(auth.base) + "/series/" + encodeURIComponent(auth.username) + "/" + encodeURIComponent(auth.password) + "/" + episodeId + "." + (ext || "mp4");
}

export function xtreamCatchupUrl(auth: XtreamAuth, streamId: string, start: string, durationMin: number): string {
  return trimSlash(auth.base) + "/streaming/timeshift.php?username=" + encodeURIComponent(auth.username) + "&password=" + encodeURIComponent(auth.password) + "&stream=" + encodeURIComponent(streamId) + "&start=" + encodeURIComponent(start) + "&duration=" + durationMin;
}

export function parseXtreamCategories(json: any): { id: string; name: string }[] {
  var arr = Array.isArray(json) ? json : [];
  var out: { id: string; name: string }[] = [];
  for (var i = 0; i < arr.length; i++) {
    out.push({ id: String(arr[i].category_id || arr[i].id || i), name: String(arr[i].category_name || arr[i].name || "") });
  }
  return out;
}

export function parseXtreamStreams(json: any): any[] {
  return Array.isArray(json) ? json : [];
}
