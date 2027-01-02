import { S, save, Source, isFav, toggleFav, remember, recentOf } from "../app/state";
import { Channel, Episode } from "../data/catalog";
import * as portal from "../data/portal";
import { ask, hold, look, nowNext, onEpg, progs, Prog } from "../data/epg";
import { catchup, recorded } from "../data/catchup";
import { schedule, Schedule, dayName } from "../ui/schedule";
import { NetError, netText, pic, getTicket, gateway, wakeGateway, gwUrl, relay, report, open as net } from "../data/net";
import { config } from "../app/config";
import { L } from "../app/i18n";
import { h, f, FEl, clear, fmt, hm, art, icoArt } from "../ui/dom";
import { icon } from "../ui/icons";
import { current, focus, focusId, move } from "../ui/nav";
import { menu, Opt, toast, dialog, closeTop, hasDialog } from "../ui/layers";
import { vlist } from "../ui/vlist";
import { Engine, Step, make, plan, world, sounds, hasAvplay, isTv, isIos, kindOf, astraHls, flussonicHls } from "./engines";
import { externals } from "./external";
import { stopRadio } from "./radio";

export interface Item {
  src: Source; t: "LIVE" | "MOVIE" | "SERIES"; rid: string; name: string; url: string; cmd?: string; ep?: number; img?: string; sub?: string;
  live: boolean; ch?: Channel; list?: Channel[]; eps?: Episode[]; at?: number; archive?: boolean; arc?: Prog;
}

var root: HTMLElement, box: FEl | null = null, v: HTMLVideoElement, osd: FEl, bar: FEl, fill: FEl, time: FEl, title: FEl, sub: FEl, state: FEl, btns: FEl, num: FEl, logo: FEl;
var item: Item, eng: Engine | null = null, run = 0, tries = 0, hideT = 0, tick = 0, numT = 0, digits = "", direct = "", offEpg: (() => void) | null = null, closed: () => void = function () { /* set on open */ }, opening: () => void = closed;
var lastSave = 0, used = "", want = false, seenAt = 0, seenT = -1, nudged = 0;
var screen = "d" + Math.random().toString(36).slice(2, 12);
/** The number of the start that has a stream passing through the server. */
var passed = 0;
/** What our server says about a film: length and sound tracks. */
interface Info { dur: number; streams: { kind: string; codec: string; h?: number; label?: string }[] }
var about: Info | null = null, base = 0, total = 0, step0: Step | null = null, aud = 0, jobId = "", pausedAt = 0, bad: { [k: string]: boolean } = {}, firstT = 0;
/** Ways that failed on this screen once go to the end of the queue until the page is closed. */
var slow: { [k: string]: boolean } = {};
/** An archive that cannot be rewound inside the picture: another minute means another address. zero: where its clock began. */
var hung: { [k: string]: number } = {}, told = 0, startAt = 0;
var fluid = false, zero = 0, nth = 0, sched: Schedule | null = null;

export function initPlayer(r: HTMLElement, onOpen: () => void, onClose: () => void): void { root = r; opening = onOpen; closed = onClose; }
export function isOpen(): boolean { return !!box; }

export function engineName(k: string): string {
  return ({
    auto: L("Авто", "Auto", "Auto"), native: L("Системный плеер", "System player", "Systemplayer"), hls: "HLS.js", ts: "mpegts.js", dash: "dash.js", avplay: "Samsung AVPlay"
  } as any)[k] || k;
}
export function engineList(): { id: string; name: string; note: string }[] {
  var l = [
    { id: "auto", name: engineName("auto"), note: L("сам подбирает плеер и переключается при ошибке", "picks a player and switches on errors", "wählt den Player und wechselt bei Fehlern") },
    { id: "native", name: engineName("native"), note: L("встроен в телевизор или браузер, меньше нагрузки", "built into the TV or browser, light", "in TV oder Browser eingebaut") },
    { id: "hls", name: "HLS.js", note: L("потоки m3u8, выбор качества и дорожек", "m3u8 streams, quality and tracks", "m3u8-Streams, Qualität und Spuren") },
    { id: "ts", name: "mpegts.js", note: L("прямой эфир MPEG-TS", "live MPEG-TS", "Live MPEG-TS") },
    { id: "dash", name: "dash.js", note: L("потоки MPEG-DASH (mpd)", "MPEG-DASH streams (mpd)", "MPEG-DASH-Streams (mpd)") }
  ];
  if (hasAvplay()) l.splice(1, 0, { id: "avplay", name: engineName("avplay"), note: L("аппаратный плеер Samsung: 4K, HEVC, AC3", "Samsung hardware player: 4K, HEVC, AC3", "Samsung-Hardwareplayer: 4K, HEVC, AC3") });
  return l;
}

function build(): void {
  v = document.createElement("video");
  v.setAttribute("playsinline", "");
  v.className = "vid";
  fill = h("fill");
  bar = f("seek", "p-seek", function () { toggle(); }, h("track", fill));
  bar._key = function (d) { if ((d === "left" || d === "right") && !item.live) { seek(d === "left" ? -30 : 30); return true; } return false; };
  bar.addEventListener("click", function (e) {
    if (item.live) return;
    var b = bar.getBoundingClientRect();
    seekTo((e.clientX - b.left) / b.width * dur());
    e.stopPropagation();
  });
  title = h("p-title"); sub = h("p-sub"); time = h("p-time"); state = h("p-state"); num = h("p-num glass off"); btns = h("p-btns"); logo = h("p-logo");
  osd = h("osd", h("p-panel glass", h("p-head", logo, h("p-text", title, sub), time), bar, btns));
  box = h("layer player", v, state, num, osd);
  box.addEventListener("mousemove", function () { wake(); });
  box.addEventListener("click", function (e) { if (e.target === v || e.target === osd || e.target === box) { if (shown()) toggle(); wake(); } });
  v.addEventListener("waiting", function () { if (eng && !eng.own) busy(true); });
  v.addEventListener("playing", function () { busy(false); });
  v.addEventListener("ended", function () { ended(); });
  v.addEventListener("play", drawPlay); v.addEventListener("pause", drawPlay);
  root.appendChild(box);
  root.classList.add("playing");
  tick = window.setInterval(progress, 500);
  offEpg = onEpg(function () { texts(); if (sched) { if (document.body.contains(sched.el)) sched.update(); else sched = null; } });
}

export function open(i: Item): void {
  stopRadio();
  if (!box) { opening(); build(); }
  else persist();
  item = i;
  tries = 0;
  hold(true);
  hung = {}; told = 0;
  about = null; aud = 0; bad = {}; base = 0; total = 0; step0 = null; fluid = false; zero = 0;
  texts();
  buttons();
  wake("p-play");
  start("");
}

export function close(): void {
  if (!box) return;
  persist();
  run++;
  stop();
  hold(false);
  clearInterval(tick); clearTimeout(hideT); clearTimeout(numT);
  if (offEpg) offEpg();
  root.removeChild(box);
  box = null;
  root.classList.remove("playing");
  closed();
}
/** The app goes to the background and comes back (widget). */
var rested = -1;
export function rest(away: boolean): void {
  if (away) {
    if (!box || !eng) return;
    rested = item.live ? 0 : now();
    persist();
    run++;
    stop();
  } else if (rested >= 0) { var at = rested; rested = -1; if (box) start("", at); }
}
function stop(): void {
  if (eng) eng.destroy();
  eng = null;
  if (passed) { fetch(gwUrl("/stop", "", "&d=" + screen + "&n=" + passed)).then(undefined, function () { /* the next stream drops it anyway */ }); passed = 0; }
  if (jobId) { fetch(gwUrl("/stop", "", "&j=" + jobId)).then(undefined, function () { /* it ends by itself in 40 s */ }); jobId = ""; }
}
function converted(): boolean { return !!step0 && (step0.how === "ts" || step0.how === "hls"); }

/** Addresses worth trying, in order. Direct first where the browser allows it: less traffic through the relay. */
async function addresses(i: Item, off: number): Promise<string[]> {
  var urls = [i.url];
  if (i.arc) urls = await catchup(i.src, i.ch!, i.arc, off);
  else if (i.src.type === "stalker" && i.cmd) urls = [await portal.link(i.src, i.cmd, i.t === "LIVE" ? "itv" : "vod", i.ep)];
  if (i.src.type === "xtream" && i.live && !i.archive) {
    var hls = i.url.replace(/\.ts$/, ".m3u8"), fmtWant = S.settings.liveFormat;
    urls = fmtWant === "ts" ? [i.url, hls] : fmtWant === "m3u8" || isTv() ? [hls, i.url] : [i.url, hls];
  }
  direct = urls[0];
  if (i.live && !i.archive) {
    var fl = flussonicHls(urls[0]);
    if (fl) urls = [fl].concat(urls);
  }
  if (i.live && isTv() && S.token && !i.archive) {
    var own = astraHls(urls[0]);
    if (own && await hasHls(own)) urls = [own].concat(urls);
  }
  return urls;
}
/** Asked once per server: does this Astra give HLS itself? Then nobody has to repack anything. */
var astra: { [host: string]: boolean } = kept("yai.astra2");
function kept(key: string): any { try { return JSON.parse(localStorage.getItem(key) || "{}") || {}; } catch (e) { return {}; } }
function keep(key: string, val: any): void { try { localStorage.setItem(key, JSON.stringify(val)); } catch (e) { /* private mode */ } }
/** The way that showed a picture last time from this provider: tried first, so the next channel does not wait for the others. */
var wins: { [k: string]: string } = kept("yai.ways"), told2 = 0;
function provider(url: string): string { return url.split("/").slice(0, 3).join("/") + " " + kindOf(url); }
function ofStep(x: Step): string { return x.how + "/" + x.kind + "/" + kindOf(x.url); }
async function hasHls(url: string): Promise<boolean> {
  var host = url.split("/")[2];
  if (astra[host] === undefined) {
    try { astra[host] = /^\s*#EXTM3U/.test(await (await net(url, 2500)).text()); } catch (e) { astra[host] = false; return false; } // a slow answer is not a «no» to be remembered
    if (astra[host]) keep("yai.astra2", astra);
  }
  return astra[host];
}
/** What did not work is remembered: a hand-over for this channel only, since the next one may have other sound. */
function way(x: Step): string { return x.how + x.kind + kindOf(x.url) + (x.how === "pass" ? item.src.id + "/" + item.rid : x.how === "direct" && x.kind === "ts" ? x.url.split("/")[2] : ""); }

/** A way of playing is being opened right now. */
var starting = false, asked0 = 0;
async function start(force: string, at?: number, only?: Step): Promise<void> {
  var my = ++run, last: any = null, i = item, notes: string[] = [], asked = false;
  if (at === undefined) at = i.live ? 0 : i.at !== undefined ? i.at : resumeOf(i);
  stop();
  busy(true);
  used = "";
  starting = true;
  asked0 = Date.now();
  try {
    // portals have one address for a whole recording; everywhere else it can begin at any minute
    var cuts = !!i.arc && i.src.type !== "stalker", off = cuts && fluid ? Math.floor(at / 60) * 60 : 0, len = i.arc ? (i.arc.b - i.arc.a) / 1000 : 0;
    var urls = await addresses(i, off);
    if (S.token) { await getTicket(); await wakeGateway(); }
    if (my !== run) return;
    var w = world(!!S.token, gateway());
    // a film with sound this screen cannot decode would play silently, so its make-up is asked first
    if (config.video && w.gw && !i.live && !cuts && !about && /^https?:/.test(urls[0]) && kindOf(urls[0]) !== "hls") {
      asked = true;
      about = await fetch(gwUrl("/probe", urls[0])).then(function (r) { return r.ok ? r.json() : null; }, function () { return null; });
      if (my !== run) return;
    }
    var tracks = about ? about.streams.filter(function (x) { return x.kind === "audio"; }) : [];
    var audioOk = !aud && (!tracks.length || sounds("native").indexOf(tracks[0].codec) >= 0);
    if (only && urls.indexOf(only.url) < 0) only = { url: urls[nth] || urls[0], kind: only.kind, how: only.how }; // portal links are new each time
    var steps = only ? [only] : plan(urls, i.live, force || S.settings.player, w, audioOk, !!i.arc, i.live && i.src.type === "stalker");
    if (!only) {
      var left = steps.filter(function (x) { return !bad[way(x)]; });
      left = left.filter(function (x) { return !slow[way(x)]; }).concat(left.filter(function (x) { return slow[way(x)]; }));
      if (left.length) steps = left; else if (steps.length) { bad = {}; throw new Error(L("все способы испробованы", "every way was tried", "alle Wege versucht")); }
      if (i.live && !i.archive && (!force && S.settings.player === "auto")) {
        var won = wins[provider(direct)];
        if (won) steps = steps.filter(function (x) { return ofStep(x) === won; }).concat(steps.filter(function (x) { return ofStep(x) !== won; }));
      }
    }
    if (i.arc && !cuts && at > 0) { var srv = steps.filter(function (x) { return kindOf(x.url) !== "ts" || x.how === "ts" || x.how === "hls"; }); if (srv.length) steps = srv; else if (config.video && w.gw) steps = [{ url: urls[0], kind: "ts", how: "ts" }]; }
    if (!steps.length) throw config.video ? new NetError("need_login") : new Error(L("напрямую телевизор это не открывает", "the TV cannot open this directly", "der Fernseher kann das nicht direkt öffnen"));
    var spent = !!asked;
    for (var n = 0; n < steps.length; n++) {
      var p = steps[n];
      try {
        if (spent && i.src.type === "stalker" && (i.cmd || i.arc)) {
          // the token in a portal link lives for a moment or for one opening: each attempt gets its own, channels too
          var place = Math.max(0, urls.indexOf(p.url)), again_ = await addresses(i, off);
          p = { url: again_[place] || again_[0], kind: p.kind, how: p.how };
          if (my !== run) return;
        }
        spent = true;
        base = 0; total = 0;
        var url = p.url, seeks = !i.arc || kindOf(p.url) === "hls" && p.how !== "hls" && p.how !== "ts";
        if (i.arc && !seeks) { base = cuts ? off : 0; total = len; }
        if (p.how === "pass" || p.how === "cf") url = await relay(p.url, true);
        // one live stream per screen: the server drops the one before, which an old TV does not always close itself
        if (p.how === "pass" && i.live) { passed = my; url += "&d=" + screen + "&n=" + my; }
        if (p.how === "hls" || p.how === "ts") {
          var more = "&d=" + screen + "&a=" + aud + "&ac=" + sounds(p.how === "ts" ? "ts" : p.kind).join(",") + (i.live ? "&live=1" : "&ss=" + (cuts ? 0 : at) + (tracks.length && about ? "&k=" + tracks.map(function (x) { return x.codec; }).join(",") + "&kd=" + (about.dur || 0) : ""));
          if (!i.live) { base = cuts ? off : at; total = len || (about ? about.dur : 0); }
          if (p.how === "ts") url = gwUrl("/ts", p.url, more);
          else {
            var r = await fetch(gwUrl("/start", p.url, more)), j: any = await r.json().catch(function () { return null; });
            if (my !== run) return;
            if (!r.ok || !j || !j.url) throw new Error("server " + ((j && j.error && j.error.code) || r.status));
            url = config.gw + j.url;
            jobId = j.url.split("/")[2];
          }
        }
        if (my !== run) return;
        if (url.charAt(0) === "/") url = location.origin + url;
        eng = make(p.kind, v);
        await eng.start(url, i.live);
        if (my !== run) return;
        starting = false;
        eng.onFatal = function (m) { if (my === run) lost(m); };
        used = p.kind;
        step0 = p;
        nth = Math.max(0, urls.indexOf(p.url));
        firstT = v.currentTime || 0;
        startAt = Date.now();
        zero = 0;
        if (i.arc) {
          var whole = eng.own ? eng.own.dur() : v.duration;
          fluid = !seeks || !(isFinite(whole) && whole > 20); // a shifted channel has no end, a recorded file has
          if (fluid && seeks) { zero = firstT; base = off; total = len; }
        }
        play();
        begin(i, i.arc && fluid ? 0 : at - base, !!only);
        if (notes.length) report("ok " + p.how + "/" + p.kind + " after " + notes.join("; "));
        return;
      } catch (e) {
        if (my !== run) return;
        last = e;
        if (i.live && wins[provider(direct)] === ofStep(p)) { delete wins[provider(direct)]; keep("yai.ways", wins); } // what worked before does not now: not first again
        notes.push(p.how + "/" + p.kind + ": " + String((e as any).message || e).slice(0, 60) + (eng && eng.why ? eng.why() : ""));
        // a provider that does not let the page read it will not let it for the next channel either
        if (p.how === "direct" && p.kind === "ts" && /NetworkError/i.test(String((e as any).message || e))) slow[way(p)] = true;
        stop();
        if ((e as any).netCode === "need_login" || (e as any).netCode === "ticket") throw e;
      }
    }
    throw last;
  } catch (e) { if (my === run) { starting = false; report("failed " + (i.live ? "live " : "film ") + notes.join("; ")); broken(e); } }
}

function resumeOf(i: Item): number {
  var r = recentOf(i.src.id, i.t, i.rid);
  return r && r.pos && r.dur && r.pos > 30 && r.pos < r.dur * 0.95 ? r.pos : 0;
}

function begin(i: Item, skip: number, quiet: boolean): void {
  busy(false);
  if (!i.live) tries = 0; // a channel has to play a few seconds first, see watchdog(): no hammering of a server that keeps cutting
  aspect();
  buttons();
  var at = i.live ? 0 : base + skip;
  if (skip > 1) seekTo(at);
  if (at > 30 && !i.arc && i.at === undefined && !quiet) toast(L("Продолжаем с ", "Resuming at ", "Weiter ab ") + fmt(at));
  if (!i.archive) remember({ src: i.src.id, t: i.t, rid: i.rid, name: i.name, url: i.url, img: i.img, at: Date.now(), pos: at || 0, dur: dur(), cmd: i.live ? undefined : i.cmd, ep: i.ep });
}

/** This way opens the stream but cannot show it: never again for this title. */
function useless(m: string): boolean {
  if (!step0 || (eng && eng.own) || Math.abs((v.currentTime || 0) - firstT) > 3) return false;
  bad[way(step0)] = slow[way(step0)] = true;
  report("dropped " + step0.how + "/" + step0.kind + ": " + m);
  return true;
}
/** Seconds already loaded after the current picture. */
function ahead(): number { if (eng && eng.own) return 0; var b = v.buffered, t = v.currentTime; for (var i = 0; i < b.length; i++) if (t >= b.start(i) - 0.2 && t <= b.end(i)) return b.end(i) - t; return 0; }
function lost(m: string): void {
  if (m !== "ended" && useless(m)) { start("", item.live ? 0 : now()); return; }
  if (!item.live) {
    if (m === "ended" || (dur() && now() > dur() - 5)) { ended(); return; }
    if ((converted() || (item.arc && fluid)) && tries++ < 3) { again(now()); return; }
    broken(new Error(m));
    return;
  }
  var my = run;
  if (m === "ended" && !v.paused && ahead() > 1.5) { // the line is cut, but there is still something to show: first play that out
    setTimeout(function () { if (my === run) lost(m); }, 400);
    return;
  }
  if (tries++ >= 5) { broken(new Error(m)); return; }
  busy(true);
  setTimeout(function () { if (my === run) start("", 0, tries < 3 && step0 ? step0 : undefined); }, Math.min(8000, 700 * tries * tries));
}
/** The same film from another minute or with another sound track: the server starts it anew. */
function again(at: number, conv?: boolean): void {
  var s0 = step0;
  if (conv && s0 && !converted() && !(item.arc && item.src.type !== "stalker")) s0 = { url: s0.url, kind: "ts", how: "ts" };
  if (s0) start("", Math.max(0, at), s0);
}
function ended(): void {
  if (item.live) return;
  var t = now();
  if (total && t < total - 20 && (converted() || (item.arc && fluid)) && t - base > 5) { again(t); return; } // the line broke, the film did not end
  persist();
  if (item.arc) { nearby(1); return; }
  if (item.eps && step(1)) return;
  close();
}

function broken(e: any): void {
  stop();
  clear(state);
  state.className = "p-state";
  var need = e && e.netCode === "need_login";
  var http = !need && e && !e.netCode;
  var pic0 = about ? about.streams.filter(function (x) { return x.kind === "video"; })[0] : null;
  dialog("ask err", [
    h("h2", L("Не удалось открыть", "Could not open", "Konnte nicht geöffnet werden")),
    h("txt", http && !config.video && !config.widget && isTv() ? L("Телевизор не берёт этот поток напрямую в Media Station X. Такие каналы открывает приложение YAiPlayer для Samsung: на сайте раздел «Smart TV».", "The TV cannot take this stream directly in Media Station X. The YAiPlayer app for Samsung opens such channels: see “Smart TV” on the website.", "Der Fernseher kann diesen Stream in Media Station X nicht direkt öffnen. Die YAiPlayer-App für Samsung kann es: siehe „Smart TV“ auf der Website.") : isIos() ? L("iPhone и iPad играют только HLS и MP4. Чаще всего канал или фильм не открывается, когда он идёт в другом формате (TS, MKV).", "iPhone and iPad play only HLS and MP4. Usually a channel or film does not open because it is sent in another format (TS, MKV).", "iPhone und iPad spielen nur HLS und MP4. Meist öffnet sich ein Sender oder Film nicht, weil er ein anderes Format hat (TS, MKV).", "iPhone та iPad відтворюють лише HLS і MP4. Найчастіше канал або фільм не відкривається, коли він іде в іншому форматі (TS, MKV).") : http ? L("Ни один встроенный плеер не смог показать этот поток: он недоступен или в формате, который браузер не понимает.", "No built-in player could show this stream: it is unavailable or in a format the browser does not support.", "Kein eingebauter Player konnte diesen Stream zeigen: nicht verfügbar oder ein nicht unterstütztes Format.") : netText(e)),
    http && e ? h("dim small", (pic0 ? L("Видео: ", "Video: ", "Video: ") + pic0.codec.toUpperCase() + (pic0.h ? " " + pic0.h + "p" : "") + " · " : "") + String(e.message || e).slice(0, 90)) : null,
    h("row",
      f("btn pri", "er-again", function () { closeTop(); tries = 0; start(""); }, icon("refresh"), L("Повторить", "Try again", "Erneut")),
      externals().length ? f("btn", "er-ext", function () { closeTop(); external(); }, icon("out"), L("Внешний плеер", "External player", "Externer Player")) : null,
      f("btn", "er-close", function () { closeTop(); close(); }, L("Закрыть", "Close", "Schließen")))
  ]);
}

function busy(on: boolean): void { clear(state); state.className = "p-state"; if (on) state.appendChild(h("spin")); }
function persist(): void {
  if (!item || item.live || item.archive || !eng) return;
  var t = now(), d = dur();
  if (t > 5 && d) remember({ src: item.src.id, t: item.t, rid: item.rid, name: item.name, url: item.url, img: item.img, at: Date.now(), pos: t, dur: d, cmd: item.cmd, ep: item.ep });
}
function now(): number { return eng && eng.own ? eng.own.time() : base + (v.currentTime || 0) - zero; }
function dur(): number { if (total) return total; var d = eng && eng.own ? eng.own.dur() : v.duration; return isFinite(d) ? d : 0; }
function paused(): boolean { return eng && eng.own ? eng.own.paused() : v.paused; }
export function play(): void {
  var late = pausedAt && Date.now() - pausedAt > (item.live ? 12000 : 30000);
  pausedAt = 0;
  want = true; seenAt = Date.now(); seenT = -1; nudged = 0;
  if (!eng) return;
  if (late && converted()) { again(now()); return; } // the server did not wait that long
  if (eng.own) eng.own.play();
  else { var p: any = v.play(); if (p && p["catch"]) p["catch"](function (e: any) { if (e && e.name === "NotAllowedError") want = false; drawPlay(); wake("p-play"); }); }
  drawPlay();
}
/** Picture without sound: this screen does not know the track, so our server repacks it as AAC. */
var mute = 0;
function deaf(): void {
  if (!eng || eng.own || converted() || !config.video || !gateway() || (!item.live && !about) || v.muted || v.paused) return;
  var a = (v as any).webkitAudioDecodedByteCount, p = (v as any).webkitVideoDecodedByteCount;
  if (a === undefined || !(p > 0) || (about && !about.streams.some(function (x) { return x.kind === "audio"; }))) return;
  if (a > 0) { mute = 0; return; }
  // some TVs never count the sound, so silence is believed only where the kind of sound is a doubtful one
  if (item.live ? !eng.odd : (about!.streams.filter(function (x) { return x.kind === "audio"; })[aud] || { codec: "" }).codec === "aac") { mute = 0; return; }
  if (++mute > 6 && item.live) {
    mute = 0;
    if (!step0) return;
    bad[way(step0)] = slow[way(step0)] = true;
    report("no sound live " + step0.how + "/" + step0.kind);
    start("");
  } else if (mute > 6 && about) { mute = 0; report("no sound " + about.streams.map(function (x) { return x.codec; }).join(",")); again(now(), true); }
}
/** A picture that should move but does not: step over a gap, press play again, and at last reconnect. */
function watchdog(): void {
  // while the next way is still opening, nothing is "standing": judging it by the previous one cut it off every 9 s
  if (!eng || !want || v.seeking || starting) return;
  var t = now();
  if (Math.abs(t - seenT) > 0.05) {
    if (!(told & 1) && isTv() && Date.now() - startAt > 25000 && !nudged) { told |= 1; report("plays 25 s " + state4()); }
    seenT = t; seenAt = Date.now(); nudged = 0; if (tries && item.live && (v.currentTime || t) - firstT > 5) tries = 0;
    return;
  }
  if (!item.live && dur() && t > dur() - 1.5) return;
  // the picture moves: remember the way that did it, and say once how long it took
  if (step0 && told2 !== startAt && moved()) {
    told2 = startAt;
    if (item.live && !item.archive) { wins[provider(direct)] = ofStep(step0); keep("yai.ways", wins); report("picture " + step0.how + "/" + step0.kind + " " + Math.round((Date.now() - asked0) / 1000) + " s"); }
  }
  var still = Date.now() - seenAt;
  // Not moved yet on a TV: it is filling its buffer, at the speed the channel arrives. Touching or
  // reopening it now starts that from nothing again, and it never gets there (journal 01.01).
  if (isTv() && !moved()) {
    if (still > 30000) { seenAt = Date.now(); nudged = 0; stuck(); }
    return;
  }
  if (still > 2500 * (nudged + 1) && nudged < 3 && !eng.own) {
    nudged++;
    if (nudged === 1) report("stall " + state4());
    var b = v.buffered;
    for (var i = 0; i < b.length; i++) if (b.end(i) > t + 0.3) { if (b.start(i) > t - 0.01) { try { v.currentTime = b.start(i) + 0.1; } catch (e) { /* not seekable */ } } break; }
    var p: any = v.play(); if (p && p["catch"]) p["catch"](function () { /* the next step will reconnect */ });
  } else if (still > 9000) { seenAt = Date.now(); nudged = 0; stuck(); }
}
/** Has this opening shown more than its first picture? */
function moved(): boolean { return !!eng && (eng.own ? eng.own.time() > 0.5 : (v.currentTime || 0) - firstT > 0.5); }
/** For the journal: how it played and what was loaded when it stopped. */
function state4(): string {
  if (!step0) return "";
  var q: any = (v as any).getVideoPlaybackQuality ? v.getVideoPlaybackQuality() : {};
  return (item.arc ? "archive " : item.live ? "live " : "film ") + step0.how + "/" + step0.kind + "/" + kindOf(step0.url) + " t=" + Math.round((v.currentTime || 0) - firstT) + " after=" + Math.round((Date.now() - startAt) / 1000) + " ahead=" + ahead().toFixed(1) + " rs=" + v.readyState + " ns=" + v.networkState + " " + v.videoWidth + "x" + v.videoHeight + " drop=" + (q.droppedVideoFrames || 0) + "/" + (q.totalVideoFrames || 0);
}
/** It stands and pressing play did not help: open it again from here, and if this way stops once more, take the next one. */
function stuck(): void {
  if (!step0) { lost("stall"); return; }
  var w = way(step0), at = item.live ? 0 : now();
  hung[w] = (hung[w] || 0) + 1;
  if (useless("stall")) { start("", at); return; }
  // Samsung's player that did not start in all that time will not at the second try either
  if (hung[w] > 1 || (item.live && eng && eng.own && !moved())) {
    bad[w] = true;
    report("left " + step0.how + "/" + step0.kind + (moved() ? ": stopped twice" : ": never moved"));
    start("", at);
  } else if (item.live) lost("stall"); else again(at);
}
export function pause(): void { want = false; pausedAt = Date.now(); if (!eng) return; if (eng.own) eng.own.pause(); else v.pause(); drawPlay(); }
export function toggle(): void { if (paused()) play(); else pause(); }
function seekTo(t: number): void { var d = dur(); t = Math.max(0, d ? Math.min(t, d - 2) : t); if (eng && eng.own) eng.own.seek(t); else if ((converted() || (item.arc && fluid)) && !item.live && !loaded(t - base + zero)) { again(t); return; } else try { v.currentTime = t - base + zero; } catch (e) { /* not seekable */ } progress(); }
function loaded(t: number): boolean { var b = v.buffered; for (var i = 0; i < b.length; i++) if (t >= b.start(i) - 0.2 && t <= b.end(i)) return true; return false; }
/** Quick presses add up: +10 +10 +10 is one jump, not three restarts. */
var jumpT = 0, jumpTo = -1;
export function seek(by: number): void {
  if (item.live) return;
  jumpTo = Math.max(0, Math.min((jumpTo >= 0 ? jumpTo : now()) + by, dur() ? dur() - 2 : 1e9));
  clearTimeout(jumpT);
  jumpT = window.setTimeout(function () { var t = jumpTo; jumpTo = -1; jumpT = 0; if (box) seekTo(t); }, converted() || (item.arc && fluid) ? 550 : 120);
  progress();
  wake();
}

function texts(): void {
  if (!box) return;
  title.textContent = item.name;
  clear(logo);
  logo.appendChild(icoArt("p-art" + (item.t === "LIVE" ? "" : " tall"), pic(item.img), item.name));
  var s = item.sub || "";
  if (item.live && item.ch) {
    var e = nowNext(item.src.id, item.ch);
    s = e.now ? hm(e.now.a) + " – " + hm(e.now.b) + "   " + e.now.t : e.next ? L("Далее ", "Next ", "Danach ") + hm(e.next.a) + "   " + e.next.t : item.sub || "";
  }
  sub.textContent = s;
}
function progress(): void {
  if (!box) return;
  // the guide goes on being read only if its list is open and still empty
  hold(!(sched && item.ch && document.body.contains(sched.el) && !progs(item.src.id, item.ch).length));
  watchdog();
  deaf();
  var a = 0, text = "";
  if (item.live) {
    var e = item.ch ? nowNext(item.src.id, item.ch).now : null;
    if (e) a = (Date.now() - e.a) / (e.b - e.a);
    text = hm(Date.now());
  } else { var d = dur(), t = jumpTo >= 0 ? jumpTo : now(); a = d ? t / d : 0; text = d ? fmt(t) + " / " + fmt(d) : fmt(t); }
  fill.style.width = Math.max(0, Math.min(1, a)) * 100 + "%";
  if (time.textContent !== text) time.textContent = text;
  if (item.arc && total && !jumpT && now() > total + 4) { ended(); return; }
  if (!item.live && Date.now() - lastSave > 15000) { lastSave = Date.now(); persist(); }
}
function drawPlay(): void {
  var b = btns.querySelector('[data-fid="p-play"]');
  if (b) { clear(b); b.appendChild(icon(paused() ? "play" : "pause")); }
}

function rb(id: string, ic: string, label: string, ok: () => void, cls?: string): FEl {
  var b = f("rb " + (cls || ""), id, function () { ok(); wake(); }, icon(ic));
  b.setAttribute("aria-label", label);
  b.setAttribute("data-tip", label);
  return b;
}
function wide(id: string, ic: string, label: string, ok: () => void): FEl { return f("rb wide", id, function () { ok(); wake(); }, icon(ic), h("", label)); }
function buttons(): void {
  var keep = current() && btns.contains(current()) ? current()!.getAttribute("data-fid") : "";
  clear(btns);
  var fav = item.archive ? null : rb("p-fav", "heart", L("Избранное", "Favourite", "Favorit"), function () {
    toast(toggleFav(item.src.id, item.t, item.rid, item.name) ? L("Добавлено в избранное", "Added to favourites", "Zu Favoriten hinzugefügt") : L("Убрано из избранного", "Removed from favourites", "Aus Favoriten entfernt"));
    buttons();
  }, isFav(item.src.id, item.t, item.rid, item.name) ? "sel" : "");
  var many = !!item.arc || (item.list && item.list.length > 1) || (item.eps && item.eps.length > 1), arc = !!item.arc;
  [
    many ? rb("p-prev", "back", arc ? L("Предыдущая передача", "Previous programme", "Vorherige Sendung") : L("Предыдущий", "Previous", "Zurück"), function () { step(-1); }) : null,
    item.live ? null : rb("p-rw", "rw", L("Назад 10 с", "Back 10 s", "10 s zurück"), function () { seek(-10); }),
    rb("p-play", paused() ? "play" : "pause", L("Пауза", "Pause", "Pause"), toggle, "big"),
    item.live ? null : rb("p-ff", "ff", L("Вперёд 10 с", "Forward 10 s", "10 s vor"), function () { seek(10); }),
    many ? rb("p-next", "next", arc ? L("Следующая передача", "Next programme", "Nächste Sendung") : L("Следующий", "Next", "Weiter"), function () { step(1); }) : null,
    item.ch ? wide("p-arch", "archive", item.ch.arch ? L("Архив", "Archive", "Archiv") : L("Программа", "Guide", "Programm"), programme) : null,
    item.live && item.ch && item.ch.arch ? wide("p-zero", "refresh", L("С начала", "From the start", "Von Anfang"), fromStart) : null,
    arc ? wide("p-live", "tv", L("В эфир", "Go live", "Live"), function () { channel(item.ch!); }) : null,
    h("grow"),
    item.list ? rb("p-list", "list", L("Каналы", "Channels", "Kanäle"), channels) : null,
    fav,
    rb("p-audio", "audio", L("Звук", "Audio", "Ton"), function () { tracks("audio"); }),
    rb("p-subs", "subs", L("Субтитры", "Subtitles", "Untertitel"), function () { tracks("subs"); }),
    rb("p-size", "size", L("Кадр", "Picture", "Bild"), sizes),
    eng && eng.levels().length > 1 ? rb("p-lvl", "quality", L("Качество", "Quality", "Qualität"), levels) : null,
    rb("p-eng", "engine", L("Плеер", "Player", "Player"), engines),
    externals().length ? rb("p-ext", "out", L("Внешний плеер", "External player", "Externer Player"), external) : null
  ].forEach(function (b) { if (b) btns.appendChild(b); });
  if (keep && !hasDialog()) focusId(keep);
}

function tracks(kind: "audio" | "subs"): void {
  if (!eng) return;
  var asked = eng;
  if (kind === "audio" && asked.learn) asked.learn().then(function () { if (eng === asked && !hasDialog()) listTracks(kind); });
  else listTracks(kind);
}
function listTracks(kind: "audio" | "subs"): void {
  if (!eng) return;
  var known = about ? about.streams.filter(function (x) { return x.kind === "audio"; }) : [];
  if (kind === "audio" && known.length > 1 && (converted() || eng.audio().length < 2) && config.video && gateway()) {
    menu(L("Звуковая дорожка", "Audio track", "Tonspur"), known.map(function (t, i) {
      return { label: t.label || L("Дорожка ", "Track ", "Spur ") + (i + 1), note: t.codec.toUpperCase(), on: i === aud, run: function () { if (i === aud) return; var p = now(); aud = i; again(p, true); } };
    }));
    return;
  }
  var e = eng, a = kind === "audio", list = a ? e.audio() : e.subs(), cur = a ? e.audioNow() : e.subNow();
  if (!list.length) { toast(a ? L("В этом потоке одна звуковая дорожка", "This stream has one audio track", "Nur eine Tonspur") : L("В этом потоке нет субтитров", "This stream has no subtitles", "Keine Untertitel")); return; }
  var o: Opt[] = list.map(function (t, i) { return { label: t.label || L("Дорожка ", "Track ", "Spur ") + (i + 1), on: t.id === cur, run: function () { if (a) e.setAudio(t.id); else e.setSub(t.id); } }; });
  if (a) {
    // the journal shows what this television really offers and whether the choice was taken
    var how = step0 ? step0.how + "/" + step0.kind : "";
    report("tracks " + how + " " + (e.about ? e.about() : list.length));
    o.forEach(function (x, i) { var run = x.run; x.run = function () { run(); setTimeout(function () { if (eng === e) report("track " + list[i].id + " chosen " + how + ": now " + e.audioNow() + " " + ((e as any).fail || "")); }, 2500); }; });
  }
  if (!a) o.unshift({ label: L("Выключить", "Off", "Aus"), on: cur < 0, run: function () { e.setSub(-1); } });
  menu(a ? L("Звуковая дорожка", "Audio track", "Tonspur") : L("Субтитры", "Subtitles", "Untertitel"), o);
}
function levels(): void {
  if (!eng) return;
  var e = eng;
  menu(L("Качество", "Quality", "Qualität"), [{ label: L("Авто", "Auto", "Auto"), on: e.levelNow() < 0, run: function () { e.setLevel(-1); } }].concat(e.levels().reverse().map(function (l) { return { label: l.label, on: l.id === e.levelNow(), run: function () { e.setLevel(l.id); } }; })));
}
export function aspectName(a: string): string { return a === "cover" ? L("Заполнить экран", "Fill the screen", "Bildschirm füllen") : a === "fill" ? L("Растянуть", "Stretch", "Strecken") : L("Как в оригинале", "Original", "Original"); }
function aspect(): void { v.style.objectFit = S.settings.aspect; if (eng && eng.own) try { eng.own.aspect(S.settings.aspect); } catch (e) { /* old firmware */ } }
function sizes(): void {
  menu(L("Формат кадра", "Picture size", "Bildformat"), (["contain", "cover", "fill"] as ("contain" | "cover" | "fill")[]).map(function (a) {
    return { label: aspectName(a), on: S.settings.aspect === a, run: function () { S.settings.aspect = a; save(); aspect(); } };
  }));
}
function engines(): void {
  menu(L("Каким плеером смотреть", "Which player to use", "Welcher Player"), engineList().map(function (x) {
    return { label: x.name, note: x.note, on: S.settings.player === x.id, run: function () { S.settings.player = x.id; save(); tries = 0; start(x.id, item.live ? 0 : now()); } };
  }), used ? L("Сейчас играет: ", "Now playing with: ", "Spielt gerade mit: ") + engineName(used) : "");
}
function external(): void {
  var go = function (e: any): void { pause(); e.open(direct || item.url, item.name); };
  menu(L("Открыть во внешнем плеере", "Open in an external player", "In externem Player öffnen"), externals().map(function (e) {
    return { label: e.name, note: e.note, on: S.settings.external === e.id, run: function () { S.settings.external = e.id; save(); go(e); } };
  }));
}

/** Programme of the channel over the picture: a past one starts from the archive at once. */
function programme(): void {
  if (!item.ch) return;
  var c = item.ch;
  sched = schedule(item.src, c, function (_c, p, on) { closeTop(); sched = null; if (!on) playArchive(item.src, c, p, item.list); else if (!item.live) channel(c); }, item.arc ? item.arc.a : 0, true);
  dialog("side sched", [h("side-h", h("h2", c.name), h("dim small", c.arch ? L("Архив ", "Archive ", "Archiv ") + c.arch + L(" дн. · ◀ ▶ другой день", " days · ◀ ▶ another day", " Tage · ◀ ▶ anderer Tag") : L("◀ ▶ другой день", "◀ ▶ another day", "◀ ▶ anderer Tag"))), sched.el]);
  sched.enter();
}
function fromStart(): void {
  var e = item.ch ? nowNext(item.src.id, item.ch).now : null;
  if (e) playArchive(item.src, item.ch!, e, item.list); else toast(L("Программа канала ещё не загрузилась", "The guide is not loaded yet", "Programm noch nicht geladen"));
}
function zap(by: number): boolean {
  var l = item.list;
  if (!l || !l.length || !item.ch) return step(by);
  channel(l[(l.indexOf(item.ch) + by + l.length) % l.length]);
  return true;
}
/** The programme before or after the one being watched; after the last recorded one comes the live channel. */
function nearby(by: number, asked?: boolean): void {
  var c = item.ch!, l = progs(item.src.id, c), at = item.arc!.a, n = -1, was = item;
  l.forEach(function (p, i) { if (p.a <= at) n = i; });
  var p = l[n + by];
  if (!p && !asked) { ask(item.src, c, true).then(function () { if (box && item === was) nearby(by, true); }); return; }
  if (p && p.b <= Date.now() && recorded(c, p)) playArchive(item.src, c, p, item.list);
  else if (by > 0) channel(c);
  else toast(L("Раньше в архиве ничего нет", "Nothing earlier in the archive", "Nichts Früheres im Archiv"));
}
export function playArchive(s: Source, c: Channel, p: Prog, list?: Channel[]): void {
  open({ src: s, t: "LIVE", rid: c.id, name: p.t, sub: c.name + " · " + L("архив", "archive", "Archiv") + " · " + dayName(p.a) + " " + hm(p.a), url: c.url, img: c.logo, live: false, archive: true, arc: p, ch: c, list: list, at: 0 });
}

function step(by: number): boolean {
  if (item.arc) { nearby(by); return true; }
  if (item.list && item.ch) return zap(by);
  if (item.eps) {
    var n = -1, eps = item.eps;
    eps.forEach(function (e, k) { if (e.id === item.rid) n = k; });
    var e = eps[n + by];
    if (!e) return false;
    persist();
    var base = item;
    open({ src: base.src, t: "SERIES", rid: e.id, name: base.name.split(" · ")[0] + " · " + epName(e), url: e.url, cmd: e.cmd, ep: e.ep, img: base.img, live: false, eps: eps });
    return true;
  }
  return false;
}
export function epName(e: Episode): string { return L("сезон ", "season ", "Staffel ") + e.season + L(", серия ", ", episode ", ", Folge ") + e.num; }

export function channelItem(s: Source, c: Channel, list: Channel[]): Item {
  return { src: s, t: "LIVE", rid: c.id, name: c.name, url: c.url, cmd: c.cmd, img: c.logo, live: true, ch: c, list: list };
}
export function channel(c: Channel): void { open(channelItem(item.src, c, item.list || [c])); ask(item.src, c); }

function channels(): void {
  var list = item.list!;
  var o = vlist({ cls: "p-chan", count: list.length, row: 3.9, seen: function (a, b) { look(item.src, list.slice(a, b)); }, item: function (i) {
    var c = list[i], e = nowNext(item.src.id, c).now;
    var x = f("ch" + (c === item.ch ? " sel" : ""), "pc-" + i, function () { closeTop(); if (c !== item.ch) channel(c); }, h("ch-n", c.num), h("ch-b", h("ch-t", c.name), e ? h("ch-e", e.t) : null));
    return x;
  } });
  dialog("side", [h("h2", L("Каналы", "Channels", "Kanäle")), o.el]);
  o.show(Math.max(0, list.indexOf(item.ch!)), true);
}

function shown(): boolean { return !!osd && !osd.classList.contains("off"); }
function wake(id?: string): void {
  if (!box) return;
  var was = shown();
  osd.classList.remove("off");
  box.classList.remove("quiet");
  if (!hasDialog() && (id || !was || !current())) { if (!focusId(id || "p-play")) focus(btns.querySelector(".f") as FEl); }
  clearTimeout(hideT);
  hideT = window.setTimeout(function () { if (!hasDialog() && !paused() && eng) hide(); else if (box) wake(); }, 5000);
}
function hide(): void { if (!box) return;  osd.classList.add("off"); if (box) box.classList.add("quiet"); }

export function back(): void { if (shown() && eng && !paused()) hide(); else close(); }

/** On the "could not open" card the remote still changes the channel. */
export function failedKey(a: string): boolean {
  if (!box || !item.live || !item.ch || !document.querySelector(".err.ask")) return false;
  if (a !== "up" && a !== "down" && a !== "chup" && a !== "chdown") return false;
  closeTop();
  return zap(a === "up" || a === "chup" ? 1 : -1);
}
export function key(a: string, digit?: number): boolean {
  if (a === "chup" || a === "chdown") return zap(a === "chup" ? 1 : -1);
  if (a === "playpause") { toggle(); wake(); return true; }
  if (a === "play") { play(); wake(); return true; }
  if (a === "pause") { pause(); wake(); return true; }
  if (a === "stop") { close(); return true; }
  if (a === "rw" && item.live && item.ch && item.ch.arch) { fromStart(); return true; }
  if (a === "ff" || a === "rw") { seek(a === "ff" ? 30 : -30); return true; }
  if (a === "info") { wake(); return true; }
  if (a === "digit") { number(digit || 0); return true; }
  var arrow = a === "up" || a === "down" || a === "left" || a === "right";
  if (item.live && !hasDialog() && (a === "up" || a === "down")) return zap(a === "up" ? 1 : -1);
  if (!shown()) {
    if (a === "ok") { wake("p-play"); return true; }
    if (!arrow) return false;
    if (item.live) { if (a === "left" && item.list) channels(); else if (a === "right" && item.ch) programme(); else wake(); }
    else if (a === "left") seek(-10); else if (a === "right") seek(10); else wake();
    return true;
  }
  if (arrow) { move(a as any); wake(); return true; }
  return false;
}
function number(d: number): void {
  if (!item.list) return;
  digits = (digits + d).slice(-5);
  num.textContent = digits;
  num.classList.remove("off");
  clearTimeout(numT);
  numT = window.setTimeout(function () {
    var want = digits;
    digits = "";
    num.classList.add("off");
    var hitCh = item.list!.filter(function (c) { return c.num === want; })[0];
    if (hitCh) channel(hitCh); else toast(L("Нет канала ", "No channel ", "Kein Kanal ") + want);
  }, 1300);
}
