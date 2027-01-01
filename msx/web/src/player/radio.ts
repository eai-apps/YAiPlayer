/** The radio's one sound: it goes on while the screens change. Streams come straight from the station. */
export interface Station { id: string; name: string; url: string; icon: string; country: string; cc: string; bitrate: number; clicks: number }

var el: HTMLAudioElement | null = null, listeners: (() => void)[] = [];
export var now: { st: Station | null; state: "stop" | "wait" | "play" | "fail" } = { st: null, state: "stop" };

function tell(state: typeof now.state): void { now.state = state; listeners.forEach(function (f) { f(); }); }
export function onRadio(f: () => void): void { listeners = [f]; }
export function playStation(st: Station): void {
  stopRadio();
  var a = el = new Audio();
  now.st = st;
  a.onplaying = function () { if (el === a) tell("play"); };
  a.onwaiting = function () { if (el === a) tell("wait"); };
  a.onerror = function () { if (el === a) tell("fail"); };
  a.src = st.url;
  tell("wait");
  var p: any = a.play();
  if (p && p.then) p.then(undefined, function () { if (el === a) tell("fail"); });
}
export function stopRadio(): void {
  if (!el) return;
  var a = el;
  el = null;
  try { a.pause(); a.removeAttribute("src"); a.load(); } catch (e) { /* gone */ }
  tell("stop");
}
export function toggleRadio(): void { if (now.state === "stop" || now.state === "fail") { if (now.st) playStation(now.st); } else stopRadio(); }
export function radioOn(): boolean { return !!el; }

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
