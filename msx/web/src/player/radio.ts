/** The radio's one sound: it goes on while the screens change. Streams come straight from the station. */
import { report } from "../data/net";
export interface Station { id: string; name: string; url: string; icon: string; country: string; cc: string; bitrate: number; clicks: number }

var el: HTMLAudioElement | null = null, av: any = null, turn = 0, asked = 0, listeners: (() => void)[] = [];
export var now: { st: Station | null; state: "stop" | "wait" | "play" | "fail" } = { st: null, state: "stop" };

function tell(state: typeof now.state): void { now.state = state; listeners.forEach(function (f) { f(); }); }
export function onRadio(f: () => void): void { listeners = [f]; }
export function playStation(st: Station): void {
  stopRadio();
  now.st = st;
  asked = Date.now();
  var w: any = typeof window !== "undefined" && (window as any).webapis;
  if (w && w.avplay) own(w.avplay, st); else page(st);
}
function sounding(how: string): void { tell("play"); report("radio " + how + " " + ((Date.now() - asked) / 1000).toFixed(1) + " s"); }
/** The widget: Samsung's player starts after one second of sound, the page's own waits several. */
function own(a: any, st: Station): void {
  var me = ++turn, up = false;
  var other = function (): void { if (me !== turn) return; clearTimeout(late); drop(); page(st); };
  var late = setTimeout(other, 6000);
  av = a;
  tell("wait");
  try {
    a.open(st.url);
    try { a.setBufferingParam("PLAYER_BUFFER_FOR_PLAY", "PLAYER_BUFFER_SIZE_IN_SECOND", 1); } catch (e) { /* this firmware keeps its own */ }
    a.setListener({
      onerror: function () { if (me !== turn) return; if (up) tell("fail"); else other(); },
      onstreamcompleted: function () { if (me === turn) tell("fail"); },
      onbufferingstart: function () { if (me === turn) tell("wait"); },
      onbufferingcomplete: function () { if (me === turn && up) tell("play"); }
    });
    a.prepareAsync(function () { if (me !== turn) return; clearTimeout(late); try { a.play(); up = true; sounding("avplay"); } catch (e) { other(); } }, other);
  } catch (e) { other(); }
}
function drop(): void {
  var a = av;
  av = null;
  turn++;
  if (!a) return;
  try { a.stop(); } catch (e) { /* not playing */ }
  try { a.close(); } catch (e) { /* not open */ }
}
function page(st: Station): void {
  var a = el = new Audio();
  var said = false;
  a.onplaying = function () { if (el !== a) return; if (said) tell("play"); else { said = true; sounding("page"); } };
  a.onwaiting = function () { if (el === a) tell("wait"); };
  a.onerror = function () { if (el === a) tell("fail"); };
  a.src = st.url;
  tell("wait");
  var p: any = a.play();
  if (p && p.then) p.then(undefined, function () { if (el === a) tell("fail"); });
}
export function stopRadio(): void {
  if (!el && !av) return;
  var a = el;
  el = null;
  drop();
  if (a) try { a.pause(); a.removeAttribute("src"); a.load(); } catch (e) { /* gone */ }
  tell("stop");
}
export function toggleRadio(): void { if (now.state === "stop" || now.state === "fail") { if (now.st) playStation(now.st); } else stopRadio(); }
export function radioOn(): boolean { return !!(el || av); }

/** HTTP(S) streams only, one entry per name: the better bitrate. A page opened by https cannot play http. */
export function stations(raw: any[], secure: boolean, limit: number): Station[] {
  var out: Station[] = [], at: { [k: string]: number } = {};
  (raw || []).forEach(function (o: any) {
    var url = String(o.url_resolved || o.url || "").trim(), name = String(o.name || "").trim();
    if (!name || !(secure ? /^https:\/\//i : /^https?:\/\//i).test(url)) return;
    var s: Station = { id: o.stationuuid || url, name: name, url: url, icon: /^https?:/.test(o.favicon || "") ? o.favicon : "", country: o.country || "", cc: String(o.countrycode || "").toUpperCase(), bitrate: o.bitrate || 0, clicks: o.clickcount || 0 };
    var key = "k" + name.toLowerCase().replace(/\s+/g, " "), i = at[key];
    if (i === undefined) { at[key] = out.length; out.push(s); }
    else if (s.bitrate > out[i].bitrate) out[i] = s;
  });
  return out.slice(0, limit);
}
