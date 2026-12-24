import { Source } from "../app/state";
import { Channel, auth } from "./catalog";
import { Prog } from "./guide-cut";
import { archive } from "./portal";
import { getJson } from "./net";
import { xtreamApi } from "./xtream";

function two(n: number): string { return (n < 10 ? "0" : "") + n; }
var zones: { [src: string]: Promise<number> } = {};
/** Minutes the panel's own clock is ahead of UTC: its archive is addressed in that time. */
function zone(s: Source): Promise<number> {
  if (!zones[s.id]) zones[s.id] = getJson(xtreamApi(auth(s))).then(function (j) {
    var i = (j && j.server_info) || {}, m = /^(\d{4})-(\d\d)-(\d\d) (\d\d):(\d\d)/.exec(String(i.time_now || ""));
    if (!m || !Number(i.timestamp_now)) throw new Error("zone");
    return Math.round((Date.UTC(+m[1], +m[2] - 1, +m[3], +m[4], +m[5]) / 1000 - Number(i.timestamp_now)) / 900) * 15;
  })["catch"](function () { delete zones[s.id]; return -new Date().getTimezoneOffset(); });
  return zones[s.id];
}

/** Can this programme be played from the archive? */
export function recorded(c: Channel, p: Prog): boolean {
  if (p.a > Date.now()) return false;
  return !!c.arch && p.b > Date.now() - c.arch * 86400000 || !!p.arch;
}

/** Archive addresses of a programme, the likeliest first; off: seconds from its start (portals cannot do that). Shapes follow CatchupUrl.kt. */
export async function catchup(s: Source, c: Channel, p: Prog, off?: number): Promise<string[]> {
  var skip = off || 0, a = Math.floor(p.a / 1000) + skip, b = Math.floor(p.b / 1000), min = Math.max(1, Math.ceil((b - a) / 60));
  if (s.type === "xtream") {
    var x = auth(s), srv = /^(\d{4})-(\d\d)-(\d\d) (\d\d):(\d\d)/.exec(p.id || "");
    var t = srv ? Date.UTC(+srv[1], +srv[2] - 1, +srv[3], +srv[4], +srv[5]) + skip * 1000 : a * 1000 + (await zone(s)) * 60000, d = new Date(t);
    var st = d.getUTCFullYear() + "-" + two(d.getUTCMonth() + 1) + "-" + two(d.getUTCDate()) + ":" + two(d.getUTCHours()) + "-" + two(d.getUTCMinutes());
    var u = encodeURIComponent(x.username), w = encodeURIComponent(x.password);
    return [x.base + "/timeshift/" + u + "/" + w + "/" + min + "/" + st + "/" + c.id + ".ts", x.base + "/streaming/timeshift.php?username=" + u + "&password=" + w + "&stream=" + c.id + "&start=" + st + "&duration=" + min];
  }
  if (s.type === "stalker") return [await archive(s, c.id, p)];
  return m3uCatchup(c, a, b, Math.floor(Date.now() / 1000));
}

function letters(t: number, f: string): string {
  var d = new Date(t * 1000);
  return f.replace(/[YmdHMS]/g, function (k) { return k === "Y" ? String(d.getUTCFullYear()) : two(k === "m" ? d.getUTCMonth() + 1 : k === "d" ? d.getUTCDate() : k === "H" ? d.getUTCHours() : k === "M" ? d.getUTCMinutes() : d.getUTCSeconds()); });
}
function join(url: string, q: string): string { q = q.replace(/^[?&]/, ""); return url + (url.indexOf("?") > 0 ? "&" : "?") + q; }

export function m3uCatchup(c: Channel, a: number, b: number, now: number): string[] {
  var kind = (c.cu || "").toLowerCase(), fix = Math.round((c.cuFix || 0) * 3600);
  a += fix; b += fix;
  var fill = function (t: string): string {
    return t.replace(/\$\{\((b|e)\)([^}:]+)(?::utc)?\}/g, function (all, k, f) {
      var v = k === "b" ? a : b;
      if (f === "timestamp") return String(v);
      return letters(v, f.replace(/yyyy/g, "Y").replace(/MM/g, "m").replace(/dd/g, "d").replace(/HH/g, "H").replace(/mm/g, "M").replace(/ss/g, "S")) || all;
    }).replace(/\$?\{([A-Za-z_][\w-]*)(?::([^}]*))?\}/g, function (all, name, arg) {
      var k = name.toLowerCase(), v = /^(start|utc|start-timestamp|utcstart)$/.test(k) ? a : /^(end|utcend|end-timestamp|stop)$/.test(k) ? b : /^(lutc|now|timenow|currenttime|timestamp)$/.test(k) ? now : -1;
      if (v >= 0) return arg ? letters(v, arg) : String(v);
      if (k === "duration" || k === "offset") { var n = k === "duration" ? b - a : now - a; return String(Number(arg) > 0 ? Math.floor(n / Number(arg)) : n); }
      return /^[YmdHMS]$/.test(name) ? letters(a, name) : all;
    });
  };
  var shift = join(c.url, "utc=" + a + "&lutc=" + now);
  if (c.cuSrc) return [kind === "append" ? join(c.url, fill(c.cuSrc)) : /^https?:/i.test(c.cuSrc) ? fill(c.cuSrc) : /^[?&]/.test(c.cuSrc) ? join(c.url, fill(c.cuSrc)) : c.url + fill(c.cuSrc)];
  var m = /^(https?:\/\/[^?]+\/)([^/?]*)(\?.*)?$/i.exec(c.url), q = (m && m[3]) || "";
  if (/^(flussonic|fs)/.test(kind) && m) {
    var d = Math.max(1, b - a);
    // a programme still on air has no finished recording yet: the shifted stream goes first
    var order = function (x: string[]): string[] { return b > now ? x.reverse() : x; };
    if (/\.m3u8$/i.test(m[2])) { var pre = /^(video|mono)/i.exec(m[2]) ? m[2].replace(/\.m3u8$/i, "") : "archive"; return order([m[1] + pre + "-" + a + "-" + d + ".m3u8" + q, m[1] + "timeshift_abs-" + a + ".m3u8" + q]); }
    return order([m[1] + "archive-" + a + "-" + d + ".ts" + q, m[1] + "timeshift_abs-" + a + ".ts" + q]);
  }
  var xc = /^(https?:\/\/[^/]+)\/(?:live\/)?([^/]+)\/([^/]+)\/(\d+)(?:\.\w+)?$/i.exec(c.url.split("?")[0]);
  if (/^(xc|xtream)/.test(kind) && xc) {
    var st = letters(a - new Date().getTimezoneOffset() * 60, "Y-m-d:H-M"), min = Math.max(1, Math.ceil((b - a) / 60));
    return [xc[1] + "/timeshift/" + xc[2] + "/" + xc[3] + "/" + min + "/" + st + "/" + xc[4] + ".ts", xc[1] + "/streaming/timeshift.php?username=" + xc[2] + "&password=" + xc[3] + "&stream=" + xc[4] + "&start=" + st + "&duration=" + min];
  }
  return [shift];
}
