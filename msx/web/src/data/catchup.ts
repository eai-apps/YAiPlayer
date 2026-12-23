import { Source } from "../app/state";
import { Channel, auth } from "./catalog";
import { Prog } from "./epg";
import { link } from "./portal";

function two(n: number): string { return (n < 10 ? "0" : "") + n; }

/** Archive address of a past programme. Shapes follow CatchupUrl.kt / XtreamClient.kt. */
export async function catchup(s: Source, c: Channel, p: Prog): Promise<string> {
  var a = Math.floor(p.a / 1000), b = Math.floor(p.b / 1000), now = Math.floor(Date.now() / 1000);
  var min = Math.max(1, Math.ceil((b - a) / 60));
  if (s.type === "xtream") {
    var d = new Date(p.a), x = auth(s);
    var st = d.getFullYear() + "-" + two(d.getMonth() + 1) + "-" + two(d.getDate()) + ":" + two(d.getHours()) + "-" + two(d.getMinutes());
    var srv = /^(\d{4}-\d\d-\d\d) (\d\d):(\d\d)/.exec(p.id || ""); // the server's own clock wins over ours
    if (srv) st = srv[1] + ":" + srv[2] + "-" + srv[3];
    return x.base + "/timeshift/" + encodeURIComponent(x.username) + "/" + encodeURIComponent(x.password) + "/" + min + "/" + st + "/" + c.id + ".ts";
  }
  if (s.type === "stalker") return link(s, "auto /media/" + (p.id || a) + ".mpg", "tv_archive");
  return m3uCatchup(c, a, b, now);
}

export function m3uCatchup(c: Channel, a: number, b: number, now: number): string {
  var kind = (c.cu || "").toLowerCase();
  var fill = function (t: string): string {
    return t.replace(/\$?\{(utc|start|timestamp|utcend|end|lutc|now|duration|offset)(?::(\d+))?\}/g, function (_m, k, div) {
      var v = k === "utcend" || k === "end" ? b : k === "lutc" || k === "now" || k === "timestamp" ? now : k === "duration" ? b - a : k === "offset" ? now - a : a;
      return String(div && Number(div) ? Math.floor(v / Number(div)) : v);
    });
  };
  if (c.cuSrc && (kind === "append")) return c.url + fill(c.cuSrc);
  if (c.cuSrc) return /^https?:/.test(c.cuSrc) ? fill(c.cuSrc) : c.url + fill(c.cuSrc);
  if (kind === "flussonic" || kind === "fs" || kind === "flussonic-hls" || kind === "flussonic-ts") {
    var m = /^(https?:\/\/[^?]+)\/([^/?]+)(\?.*)?$/.exec(c.url);
    if (m) return m[1] + (/\.m3u8$/.test(m[2]) ? "/archive-" + a + "-" + (b - a) + ".m3u8" : "/timeshift_abs-" + a + ".ts") + (m[3] || "");
  }
  return c.url + (c.url.indexOf("?") > 0 ? "&" : "?") + "utc=" + a + "&lutc=" + now;
}
