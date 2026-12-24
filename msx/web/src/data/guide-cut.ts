// Cuts a big XMLTV file down to one playlist: only its channels, only the wanted days. Fed piece by piece, so the
// file never sits in memory as a whole. Runs in the worker; the page itself uses it only where workers are missing.
export interface CutJob { ids: { [k: string]: 1 }; names: { [k: string]: 1 }; from: number; to: number }

export function norm(s: string): string { return String(s || "").toLowerCase().replace(/\b(hd|fhd|uhd|4k|sd|hevc)\b/g, "").replace(/[^a-zа-яёіїєґ0-9]+/gi, ""); }
export function plain(s: string): string {
  if (s.indexOf("<") >= 0) s = s.replace(/<!\[CDATA\[|\]\]>/g, "").replace(/<[^>]+>/g, "");
  if (s.indexOf("&") >= 0) s = s.replace(/&quot;/g, '"').replace(/&#0?39;|&apos;/g, "'").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&#(\d+);/g, function (_m, n) { return String.fromCharCode(+n); }).replace(/&amp;/g, "&");
  return s.replace(/\s+/g, " ").trim();
}
function attr(t: string, name: string): string {
  var i = t.indexOf(name + "=");
  if (i < 0) return "";
  var q = t.charAt(i + name.length + 1), a = i + name.length + 2, b = t.indexOf(q, a);
  return b < 0 ? "" : t.slice(a, b);
}
function inner(b: string, tag: string): string {
  var i = b.indexOf("<" + tag);
  if (i < 0) return "";
  var a = b.indexOf(">", i), z = b.indexOf("</" + tag, a);
  return a < 0 || z < 0 ? "" : plain(b.slice(a + 1, z));
}
/** "20261224203000 +0200" → ms */
export function xmlTime(s: string): number {
  if (s.length < 12) return 0;
  var t = Date.UTC(+s.slice(0, 4), +s.slice(4, 6) - 1, +s.slice(6, 8), +s.slice(8, 10), +s.slice(10, 12), +s.slice(12, 14) || 0);
  var z = /([+-])(\d\d):?(\d\d)\s*$/.exec(s.slice(12));
  if (z) t -= (z[1] === "-" ? -1 : 1) * (+z[2] * 60 + +z[3]) * 60000;
  return isNaN(t) ? 0 : t;
}

export class Cutter {
  /** playlist key ("tvg id" or "~name") → id inside the file */
  map: { [k: string]: string } = {};
  /** id → lines "start \t stop \t title \t text" */
  out: { [id: string]: string } = {};
  size = 0; count = 0;
  private want: { [raw: string]: string | 0 } = {}; private rest = ""; private job: CutJob;
  constructor(job: CutJob) { this.job = job; }

  push(chunk: string): void {
    var text = this.rest + chunk, pos = 0;
    for (;;) {
      var p = text.indexOf("<programme", pos), c = pos >= 0 ? text.indexOf("<channel", pos) : -1;
      if (c >= 0 && (p < 0 || c < p)) {
        var e = text.indexOf("</channel>", c);
        if (e < 0) { pos = c; break; }
        this.channel(text.slice(c, e));
        pos = e + 10;
        continue;
      }
      if (p < 0) { pos = Math.max(pos, text.length - 12); break; }
      var z = text.indexOf("</programme>", p);
      if (z < 0) { pos = p; break; }
      this.programme(text, p, z);
      pos = z + 12;
    }
    this.rest = text.slice(pos);
  }
  private channel(b: string): void {
    var raw = attr(b, "id"), id = plain(raw).toLowerCase(), hit = false;
    if (!raw) return;
    if (this.job.ids[id] === 1) { this.map[id] = id; hit = true; }
    var i = 0;
    while ((i = b.indexOf("<display-name", i)) >= 0) {
      var a = b.indexOf(">", i), z = b.indexOf("<", a);
      if (a < 0) break;
      var n = norm(plain(b.slice(a + 1, z < 0 ? b.length : z)));
      if (n && this.job.names[n] === 1 && !this.map["~" + n]) { this.map["~" + n] = id; hit = true; }
      i = a;
    }
    this.want[raw] = hit ? id : 0;
  }
  private programme(t: string, p: number, z: number): void {
    var g = t.indexOf(">", p), head = t.slice(p, g), raw = attr(head, "channel"), id = this.want[raw];
    if (id === undefined) { // a file without a channel list
      var low = plain(raw).toLowerCase();
      id = this.want[raw] = this.job.ids[low] === 1 ? low : 0;
      if (id) this.map[low] = low;
    }
    if (!id) return;
    var a = xmlTime(attr(head, "start")), b = xmlTime(attr(head, "stop"));
    if (!a || a > this.job.to || (b || a + 3600000) < this.job.from) return;
    var body = t.slice(g + 1, z), line = a.toString(36) + "\t" + (b || 0).toString(36) + "\t" + (inner(body, "title") || "—") + "\t" + inner(body, "desc").slice(0, 300) + "\n";
    this.out[id] = (this.out[id] || "") + line;
    this.size += line.length; this.count++;
  }
}

export interface Prog { a: number; b: number; t: string; d?: string; id?: string; arch?: boolean }
export function lines(s: string): Prog[] {
  var o: Prog[] = [];
  s.split("\n").forEach(function (l) {
    var x = l.split("\t");
    if (x.length > 2) o.push({ a: parseInt(x[0], 36), b: parseInt(x[1], 36), t: x[2], d: x[3] });
  });
  o.sort(function (x, y) { return x.a - y.a; });
  return o.filter(function (p, i) {
    if (i && p.a === o[i - 1].a) return false;
    if (!p.b || p.b <= p.a) p.b = o[i + 1] ? o[i + 1].a : p.a + 3600000;
    return true;
  });
}
