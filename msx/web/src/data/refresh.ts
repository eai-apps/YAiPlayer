// How often a playlist and its guide are renewed (SYNC_API §17), and whether heavy work may run now.
var START = Date.now();
export var PLAYLIST_VALUE = /^(OFF|STARTUP|HOURS_6|HOURS_12|MANUAL:\d{1,2})$/;
export var EPG_VALUE = /^(OFF|STARTUP|HOURS_(1|3|6|12|24|48)|MANUAL:\d{1,2})$/;

/** Is something saved at `at` due again? Without a setting the app's own age `usual` applies. */
export function stale(setting: string | undefined, at: number, usual: number, now?: number): boolean {
  var t = now || Date.now();
  if (!setting) return t - at > usual;
  if (setting === "OFF") return false;
  if (setting === "STARTUP") return at < START;
  var n = parseInt(setting.replace(/\D/g, ""), 10) || 1;
  return t - at > n * (setting.indexOf("MANUAL") === 0 ? 86400000 : 3600000);
}

var playing = false;
export function setBusy(on: boolean): void { playing = on; }
export function busyNow(): boolean { return playing; }
