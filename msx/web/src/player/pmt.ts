/**
 * What a transport stream says about itself: its table lists every sound track and subtitle with a language.
 * Samsung's player often leaves the language out, and mpegts.js knows only the first sound track.
 */
export interface Sound { lang: string; js: boolean } // js: mpegts.js can play it
export interface Streams { audio: Sound[]; subs: string[] }

/** stream_type values mpegts.js takes as sound; the same list is counted in the patch of the library (vite.config.ts). */
const JS_SOUND = [3, 4, 15, 17, 129, 135];

function section(b: Uint8Array, start: number, pid: number): Uint8Array | null {
  var out: number[] = [], need = 0;
  for (var i = start; i + 188 <= b.length; i += 188) {
    if (b[i] !== 0x47 || (((b[i + 1] & 0x1f) << 8) | b[i + 2]) !== pid || !(b[i + 3] & 0x10)) continue;
    var p = i + 4;
    if (b[i + 3] & 0x20) p += 1 + b[i + 4];
    if (b[i + 1] & 0x40) { p += 1 + b[p]; out = []; need = 0; } // a section begins here
    else if (!out.length) continue;
    for (; p < i + 188; p++) out.push(b[p]);
    if (!need && out.length >= 3) need = 3 + (((out[1] & 0x0f) << 8) | out[2]);
    if (need && out.length >= need) return new Uint8Array(out.slice(0, need));
  }
  return null;
}

function text(b: Uint8Array, at: number): string { return String.fromCharCode(b[at], b[at + 1], b[at + 2]); }

export function parsePmt(b: Uint8Array): Streams | null {
  var start = 0;
  while (start < b.length - 376 && !(b[start] === 0x47 && b[start + 188] === 0x47 && b[start + 376] === 0x47)) start++;
  var pat = section(b, start, 0);
  if (!pat || pat[0] !== 0) return null;
  var pid = 0;
  for (var k = 8; k + 4 <= pat.length - 4 && !pid; k += 4) if ((pat[k] << 8) | pat[k + 1]) pid = ((pat[k + 2] & 0x1f) << 8) | pat[k + 3];
  var s = pid ? section(b, start, pid) : null;
  if (!s || s[0] !== 2) return null;
  var res: Streams = { audio: [], subs: [] };
  var i = 12 + (((s[10] & 0x0f) << 8) | s[11]);
  while (i + 5 <= s.length - 4) {
    var type = s[i], len = ((s[i + 3] & 0x0f) << 8) | s[i + 4], lang = "", ac3 = false, subs: string[] = [];
    for (var d = i + 5; d + 2 <= i + 5 + len && d + 2 <= s.length; d += 2 + s[d + 1]) {
      var tag = s[d], n = s[d + 1];
      if (tag === 0x0a && n >= 3) lang = text(s, d + 2);
      else if (tag === 0x6a || tag === 0x7a) ac3 = true;
      else if (tag === 0x59) for (var e = 0; e + 8 <= n; e += 8) subs.push(text(s, d + 2 + e));
    }
    if (JS_SOUND.indexOf(type) >= 0) res.audio.push({ lang: lang, js: true });
    else if (type === 6 && ac3) res.audio.push({ lang: lang, js: false });
    else if (type === 6) res.subs = res.subs.concat(subs);
    i += 5 + len;
  }
  return res;
}

/** The beginning of a channel, read only until the table is seen. null: not a transport stream, or not given. */
export function probe(url: string): Promise<Streams | null> {
  return new Promise(function (ok) {
    var x = new XMLHttpRequest(), done = false, seen = 0, t = 0;
    var end = function (r: Streams | null): void { if (done) return; done = true; clearTimeout(t); ok(r); try { x.abort(); } catch (e) { /* closed */ } };
    var look = function (): void {
      var s = x.responseText || "";
      if (s.length - seen < 18800 && x.readyState !== 4) return;
      seen = s.length;
      var b = new Uint8Array(s.length);
      for (var i = 0; i < s.length; i++) b[i] = s.charCodeAt(i) & 0xff;
      var r = parsePmt(b);
      if (r) end(r); else if (s.length > 1500000 || x.readyState === 4) end(null);
    };
    try {
      x.open("GET", url);
      x.overrideMimeType("text/plain; charset=x-user-defined");
      x.onprogress = look; x.onload = look; x.onerror = function () { end(null); };
      t = window.setTimeout(function () { end(null); }, 5000);
      x.send();
    } catch (e) { end(null); }
  });
}
