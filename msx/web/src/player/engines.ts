// Every way this page can play a stream. "auto" walks through the suitable ones until a picture appears.
import { part } from "../app/parts";
import { probe, Streams } from "./pmt";
import { S } from "../app/state";
import { config } from "../app/config";
import { langName, extraLang } from "./lang";

export interface Track { id: number; label: string }
export interface Engine {
  name: string;
  start(url: string, live: boolean): Promise<void>;
  destroy(): void;
  audio(): Track[]; audioNow(): number; setAudio(id: number): void;
  subs(): Track[]; subNow(): number; setSub(id: number): void;
  levels(): Track[]; levelNow(): number; setLevel(id: number): void;
  /** Asks the stream about its tracks before their list is shown. */
  learn?(): Promise<void>;
  onFatal: (msg: string) => void;
  /** The sound of a live stream is of a kind many screens cannot decode (MP2, AC3). */
  odd?: boolean;
  /** For the journal: the sound tracks as the player itself describes them. */
  about?: () => string;
  /** For the journal, when it did not start: what had arrived by then. */
  why?: () => string;
  // AVPlay draws outside <video>, so it answers these itself
  own?: { play(): void; pause(): void; paused(): boolean; time(): number; dur(): number; seek(t: number): void; aspect(a: string): void };
}

export type Kind = "native" | "hls" | "ts" | "dash" | "avplay";

export function kindOf(url: string): "hls" | "ts" | "dash" | "file" {
  var u = url.split("#")[0].toLowerCase();
  var path = u.split("?")[0];
  if (/\.m3u8?$/.test(path) || /[?&](type|output)=m3u8|\.m3u8/.test(u)) return "hls";
  if (/\.mpd$/.test(path)) return "dash";
  if (/\.(mp4|mkv|avi|mov|webm|m4v|mp3|aac|wmv|flv)$/.test(path)) return "file";
  if (/\.(ts|mts|m2ts)$/.test(path) || /extension=ts|output=ts/.test(u)) return "ts";
  return "ts"; // bare live addresses are nearly always MPEG-TS
}

function mse(): boolean { return !!((window as any).MediaSource || (window as any).WebKitMediaSource || (window as any).ManagedMediaSource); }
export function hasAvplay(): boolean { var w = (window as any).webapis; return !!(w && w.avplay); }
export function nativeHls(): boolean { return !!document.createElement("video").canPlayType("application/vnd.apple.mpegurl"); }
/** iPhone and iPad (a new iPad calls itself a Mac). They play HLS and MP4 with their own player only. */
export function isIos(): boolean { return /iPhone|iPad|iPod/.test(navigator.userAgent) || (/Macintosh/.test(navigator.userAgent) && (navigator as any).maxTouchPoints > 1); }
export function isTv(): boolean { return /tizen|web0?s|smart-?tv|hbbtv|netcast|viera|vidaa/i.test(navigator.userAgent); }

/** Astra gives the same channel as HLS too, if its owner has switched that on: /play/<id> and /play/<id>/index.m3u8. */
export function astraHls(url: string): string {
  var m = /^(https?:\/\/[^\/]+\/play\/[^\/?#.]+)\/?(\?[^#]*)?$/i.exec(url);
  return m ? m[1] + "/index.m3u8" + (m[2] || "") : "";
}

/** Flussonic gives a channel as a bare TS (/name/mpegts) and as HLS (/name/index.m3u8). A TV takes only the HLS one directly. */
export function flussonicHls(url: string): string {
  var m = /^(https?:\/\/[^\/?#]+\/[^?#]+)\/mpegts(\?[^#]*)?$/i.exec(url);
  return m ? m[1] + "/index.m3u8" + (m[2] || "") : "";
}

/** Sound formats this screen can play: inside its own player, or through MSE. */
export function sounds(kind: Kind): string[] {
  var v = document.createElement("video"), M = (window as any).MediaSource, own = kind === "native" || kind === "avplay";
  var can = function (c: string): boolean {
    var t = 'audio/mp4; codecs="' + c + '"';
    return own ? !!v.canPlayType(t) : !!(M && M.isTypeSupported && M.isTypeSupported(t));
  };
  var o = ["aac"];
  if (can("ac-3") || (own && isTv())) o.push("ac3");
  if (can("ec-3") || (own && isTv())) o.push("eac3");
  if (own) o.push("mp3", "opus", "vorbis", "flac");
  return o;
}

/** pass: the stream as it is; hls / ts: repacked by our server (picture untouched, sound made playable). */
export interface Step { url: string; kind: Kind; how: "direct" | "pass" | "hls" | "ts" | "cf" }
export interface World { video?: boolean; tizen?: boolean; tv: boolean; avplay: boolean; mse: boolean; hls: boolean; https: boolean; token: boolean; gw: boolean; ios?: boolean }
export function world(token: boolean, gw: boolean): World {
  return { video: config.video, tizen: /tizen/i.test(navigator.userAgent), tv: isTv(), avplay: hasAvplay(), mse: mse(), hls: nativeHls() || isTv(), https: location.protocol === "https:", token: token, gw: gw && token, ios: isIos() };
}

/**
 * What to try and in which order. The screen does the work wherever it can: our server only hands the bytes on
 * ("pass"), and repacks ("hls", "ts") as the last resort, because it is a small one.
 * rec: an archive recording. It arrives as fast as the line allows and would overflow a TV's memory, so there our
 * server hands it out at watching speed (picture and sound copied) before anything else is tried.
 */
export function plan(urls: string[], live: boolean, choice: string, w: World, audioOk: boolean, rec?: boolean, jsFirst?: boolean): Step[] {
  var out: Step[] = [];
  urls.forEach(function (u) {
    var k = kindOf(u), http = u.indexOf("http:") === 0 && w.https, add = function (kind: Kind, how: Step["how"]): void {
      if (w.video === false && how !== "direct") return; // video never goes through a server of ours
      if (kind === "avplay" && !w.avplay) return;
      if (kind !== "native" && kind !== "avplay" && !w.mse) return;
      if ((how === "pass" || how === "hls" || how === "ts") && !w.gw) return;
      if (how === "cf" && (!w.token || w.gw)) return;
      if (how === "direct" && http && kind !== "avplay") return;
      out.push({ url: u, kind: kind, how: how });
    };
    var abs = /^https?:/.test(u);
    add("avplay", "direct");
    if (k === "hls") {
      // jsFirst: portal channels, which the Samsung's own player opens and then stands still (journal 31.12)
      var one: Kind = w.ios || (w.tv && w.hls && !(jsFirst && w.mse)) ? "native" : "hls", two: Kind = one === "native" ? "hls" : "native";
      if (!http) { add(one, "direct"); add(two, "direct"); }
      if (abs) { add(one, "pass"); add(two, "pass"); add(one, "cf"); add(two, "cf"); }
    } else if (k === "dash") {
      add("dash", "direct");
      if (abs) { add("dash", "pass"); add("dash", "cf"); }
    } else if (k === "file") {
      if (audioOk) { add("native", "direct"); if (abs) { add("native", "pass"); add("native", "cf"); } }
    } else {
      // an http page: the TV takes the stream from the provider itself, nothing goes through our server
      // a Samsung shows the first frame and then fills about 10 s before it moves: the watchdog has to wait for that
      if (w.tv && !w.https && abs && audioOk) add("native", "direct");
      if (!w.tv || !w.https) add("ts", "direct");
      if (abs && !(rec && w.gw)) { if (audioOk) add("ts", "pass"); add("ts", "cf"); }
    }
    if (abs && rec && w.gw && k === "ts") {
      // in pieces, taken as needed: an endless body would fill the memory of a TV and then break
      if (w.tv) { add("hls", "hls"); add("native", "hls"); add("ts", "ts"); } else { add("ts", "ts"); add("hls", "hls"); }
      add("ts", "pass");
      return;
    }
    if (abs && k !== "dash") {
      // live on a TV: its own HLS player first; films: a plain TS first, it can start at any minute
      if (live && w.tv && w.hls) { add("native", "hls"); add("ts", "ts"); add("hls", "hls"); }
      else { add("ts", "ts"); add(w.tv && w.hls ? "native" : "hls", "hls"); }
    }
  });
  if (choice && choice !== "auto") {
    var first = out.filter(function (s) { return s.kind === choice; });
    out = first.concat(out.filter(function (s) { return s.kind !== choice; }));
  }
  return out;
}

abstract class Base implements Engine {
  name = ""; v: HTMLVideoElement; why?: () => string; onFatal = function (_m: string) { /* set by the player */ };
  constructor(v: HTMLVideoElement) { this.v = v; }
  abstract start(url: string, live: boolean): Promise<void>;
  destroy(): void { try { this.v.pause(); this.v.removeAttribute("src"); this.v.load(); } catch (e) { /* gone */ } }
  audio(): Track[] {
    var l = (this.v as any).audioTracks, o: Track[] = [];
    for (var i = 0; l && i < l.length; i++) o.push({ id: i, label: langName(l[i].language) || l[i].label || "" });
    return o;
  }
  about(): string { var l = (this.v as any).audioTracks, o: string[] = []; for (var i = 0; l && i < l.length; i++) o.push((l[i].enabled ? "*" : "") + (l[i].id || "") + ":" + (l[i].language || "") + ":" + (l[i].label || "")); return o.join(" "); }
  audioNow(): number { var l = (this.v as any).audioTracks; for (var i = 0; l && i < l.length; i++) if (l[i].enabled) return i; return 0; }
  setAudio(id: number): void { var l = (this.v as any).audioTracks; for (var i = 0; l && i < l.length; i++) l[i].enabled = i === id; }
  subs(): Track[] {
    var l = this.v.textTracks, o: Track[] = [];
    for (var i = 0; l && i < l.length; i++) if (l[i].kind !== "metadata") o.push({ id: i, label: l[i].label || l[i].language || "" });
    return o;
  }
  subNow(): number { var l = this.v.textTracks; for (var i = 0; l && i < l.length; i++) if (l[i].mode === "showing") return i; return -1; }
  setSub(id: number): void { var l = this.v.textTracks; for (var i = 0; l && i < l.length; i++) l[i].mode = i === id ? "showing" : "disabled"; }
  levels(): Track[] { return []; }
  levelNow(): number { return -1; }
  setLevel(_id: number): void { /* only adaptive engines */ }
  /** Resolves on the first real data, rejects on the first error or after the wait. */
  ready(ms: number): Promise<void> {
    var v = this.v;
    return new Promise(function (ok, bad) {
      var end = function (fn: () => void) { clearTimeout(t); v.removeEventListener("loadeddata", good); v.removeEventListener("error", err); fn(); };
      var good = function () { end(ok); };
      var err = function () { end(function () { bad(new Error("media " + (v.error ? v.error.code : ""))); }); };
      var t = setTimeout(function () { end(function () { bad(new Error("timeout")); }); }, ms);
      v.addEventListener("loadeddata", good);
      v.addEventListener("error", err);
    });
  }
}

class Native extends Base {
  name = "native";
  late: (() => void) | null = null;
  async start(url: string): Promise<void> {
    var r = this.ready(15000), self = this;
    this.v.src = url;
    this.v.load();
    // an iPhone does not start reading a stream until it is told to play
    if (isIos()) { var p: any = this.v.play(); if (p && p.then) p.then(undefined, function () { /* the player asks again */ }); }
    await r;
    // it can also break after the first picture
    this.late = function () { self.onFatal("media " + (self.v.error ? self.v.error.code : "")); };
    this.v.addEventListener("error", this.late);
  }
  destroy(): void { if (this.late) this.v.removeEventListener("error", this.late); this.late = null; super.destroy(); }
}

class Hls extends Base {
  name = "hls"; h: any = null;
  async start(url: string, live: boolean): Promise<void> {
    var H: any = (await part(import("hls.js")))["default"];
    if (!H.isSupported()) throw new Error("no MSE");
    var self = this;
    var h = this.h = new H({ enableWorker: !isTv(), maxBufferLength: S.settings.buffer, maxMaxBufferLength: S.settings.buffer * 3, backBufferLength: isTv() ? 10 : 30, maxBufferSize: (isTv() ? 24 : 60) * 1e6, liveSyncDurationCount: 3, startPosition: live ? -1 : 0 });
    var up = false, media = 0;
    var wait = this.ready(25000);
    var first = new Promise<void>(function (_ok, bad) {
      h.on(H.Events.ERROR, function (_e: any, d: any) {
        if (!d.fatal) return;
        if (d.type === "mediaError" && media++ < 2) { h.recoverMediaError(); return; }
        if (up && live && d.type === "networkError" && media++ < 4) { h.startLoad(); return; }
        if (up) self.onFatal(d.details); else bad(new Error(d.details + (d.response ? " " + d.response.code : "")));
      });
    });
    h.loadSource(url);
    h.attachMedia(this.v);
    await Promise.race([wait, first]);
    up = true;
  }
  destroy(): void { if (this.h) this.h.destroy(); this.h = null; super.destroy(); }
  audio(): Track[] { return this.h ? this.h.audioTracks.map(function (t: any, i: number) { return { id: i, label: langName(t.lang) || t.name || "" }; }) : []; }
  audioNow(): number { return this.h ? this.h.audioTrack : 0; }
  setAudio(id: number): void { if (this.h) this.h.audioTrack = id; }
  subs(): Track[] { return this.h ? this.h.subtitleTracks.map(function (t: any, i: number) { return { id: i, label: t.name || t.lang || "" }; }) : []; }
  subNow(): number { return this.h ? this.h.subtitleTrack : -1; }
  setSub(id: number): void { if (this.h) { this.h.subtitleDisplay = id >= 0; this.h.subtitleTrack = id; } }
  levels(): Track[] { return this.h ? this.h.levels.map(function (l: any, i: number) { return { id: i, label: (l.height ? l.height + "p" : "") + (l.bitrate ? " · " + (l.bitrate / 1e6).toFixed(1) + " Mbit" : "") }; }) : []; }
  levelNow(): number { return this.h && !this.h.autoLevelEnabled ? this.h.currentLevel : -1; }
  setLevel(id: number): void { if (this.h) this.h.nextLevel = id; }
}

class Ts extends Base {
  name = "ts"; p: any = null; odd = false; url = ""; live = false; sound = 0; found: Streams | null = null;
  async start(url: string, live: boolean): Promise<void> {
    this.url = url; this.live = live;
    (window as any).__yaiAudio = this.sound;
    var m: any = await part(import("mpegts.js"));
    m = m["default"] || m;
    if (!m.isSupported()) throw new Error("no MSE");
    var self = this, up = false, speed = -1, frames = 0, info = 0;
    this.why = function () { return " kbs=" + Math.round(speed) + " fr=" + frames + " info=" + info + " rs=" + self.v.readyState + " buf=" + self.v.buffered.length; };
    var p = this.p = m.createPlayer({ type: "mpegts", isLive: live, url: url }, { enableWorker: false, enableStashBuffer: true, stashInitialSize: (live ? 128 : 384) * 1024, lazyLoad: false, autoCleanupSourceBuffer: true, autoCleanupMaxBackwardDuration: isTv() ? 25 : 180, autoCleanupMinBackwardDuration: isTv() ? 12 : 120, liveBufferLatencyChasing: false });
    var wait = this.ready(25000);
    var first = new Promise<void>(function (_ok, bad) {
      p.on(m.Events.ERROR, function (t: any, d: any) { if (up) self.onFatal(t + " " + d); else bad(new Error(t + " " + d)); });
      p.on(m.Events.STATISTICS_INFO, function (i: any) { speed = i.speed || 0; frames = i.decodedFrames || 0; });
      p.on(m.Events.MEDIA_INFO, function (i: any) { info = 1; self.odd = !!i && !!i.audioCodec && !/^mp4a\.40\.(2|5|29)$/.test(i.audioCodec); });
      p.on(m.Events.LOADING_COMPLETE, function () { if (up && live) self.onFatal("ended"); });
    });
    p.attachMediaElement(this.v);
    p.load();
    await Promise.race([wait, first]);
    up = true;
  }
  destroy(): void { if (this.p) { try { this.p.destroy(); } catch (e) { /* half-open */ } } this.p = null; super.destroy(); }
  learn(): Promise<void> { var self = this; return probe(this.url).then(function (r) { self.found = r; }); }
  audio(): Track[] { return this.found ? this.found.audio.filter(function (a) { return a.js; }).map(function (a, i) { return { id: i, label: langName(a.lang) }; }) : super.audio(); }
  audioNow(): number { return this.found ? this.sound : super.audioNow(); }
  /** Another track means the channel is taken anew: the library decides which one only at the start. */
  setAudio(id: number): void {
    if (!this.found) { super.setAudio(id); return; }
    var self = this;
    this.sound = id;
    if (this.p) { try { this.p.destroy(); } catch (e) { /* half-open */ } } this.p = null;
    this.start(this.url, this.live).then(function () { self.v.play(); }, function (e: any) { self.onFatal(String((e && e.message) || e)); });
  }
}

class Dash extends Base {
  name = "dash"; p: any = null;
  async start(url: string): Promise<void> {
    await script(config.base + "vendor/dash.js");
    var D = (window as any).dashjs, self = this, up = false;
    var p = this.p = D.MediaPlayer().create();
    var wait = this.ready(25000);
    var first = new Promise<void>(function (_ok, bad) { p.on("error", function (e: any) { var c = "dash " + ((e.error && e.error.code) || ""); if (up) self.onFatal(c); else bad(new Error(c)); }); });
    p.initialize(this.v, url, true);
    await Promise.race([wait, first]);
    up = true;
  }
  destroy(): void { if (this.p) this.p.reset(); this.p = null; super.destroy(); }
}

/** Samsung's own player: hardware HEVC, AC3 and 4K on Tizen. */
class Avplay extends Base {
  name = "avplay"; a: any; obj: HTMLElement | null = null; st = false;
  constructor(v: HTMLVideoElement) {
    super(v);
    var self = this;
    var a = this.a = (window as any).webapis.avplay;
    this.own = {
      play: function () { a.play(); self.st = false; }, pause: function () { a.pause(); self.st = true; }, paused: function () { return self.st; },
      time: function () { try { return a.getCurrentTime() / 1000; } catch (e) { return 0; } }, dur: function () { try { return a.getDuration() / 1000; } catch (e) { return 0; } },
      seek: function (t) { a.seekTo(Math.max(0, Math.floor(t * 1000))); },
      aspect: function (x) { a.setDisplayMethod(x === "contain" ? "PLAYER_DISPLAY_MODE_LETTER_BOX" : "PLAYER_DISPLAY_MODE_FULL_SCREEN"); }
    };
  }
  own: NonNullable<Engine["own"]>;
  url = ""; found: Streams | null = null;
  learn(): Promise<void> {
    var self = this;
    if (!this.list("AUDIO").some(function (t) { return !t.label; }) || /\.m3u8|\.mp4|\.mkv/i.test(this.url)) return Promise.resolve();
    return probe(this.url).then(function (r) { self.found = r; });
  }
  start(url: string, live?: boolean): Promise<void> {
    var a = this.a, self = this;
    this.url = url;
    var o = this.obj = document.createElement("object");
    o.setAttribute("type", "application/avplayer");
    o.className = "avplay";
    document.documentElement.classList.add("av"); // the picture lies behind the page
    this.v.parentNode!.insertBefore(o, this.v);
    return new Promise(function (ok, bad) {
      var up = false;
      a.open(url);
      a.setDisplayRect(0, 0, 1920, 1080);
      // its own measure is 10 s before a picture moves; for a channel 1 is enough
      if (live) try { a.setBufferingParam("PLAYER_BUFFER_FOR_PLAY", "PLAYER_BUFFER_SIZE_IN_SECOND", 1); } catch (e) { /* this firmware keeps its own */ }
      a.setListener({ onerror: function (e: any) { if (up) self.onFatal(String(e)); else bad(new Error(String(e))); }, onstreamcompleted: function () { self.onFatal("ended"); } });
      var late = setTimeout(function () { bad(new Error("timeout")); }, 20000);
      a.prepareAsync(function () { clearTimeout(late); up = true; try { a.play(); ok(); } catch (e) { bad(new Error(String((e as any).name || e))); } }, function (e: any) { clearTimeout(late); bad(new Error(String((e && e.name) || e))); });
    });
  }
  destroy(): void { document.documentElement.classList.remove("av"); try { this.a.stop(); } catch (e) { /* not playing */ } try { this.a.close(); } catch (e) { /* not open */ } if (this.obj && this.obj.parentNode) this.obj.parentNode.removeChild(this.obj); this.obj = null; }
  list(type: string): Track[] {
    try {
      return this.a.getTotalTrackInfo().filter(function (t: any) { return t.type === type; }).map(function (t: any) {
        return { id: t.index, label: extraLang(t.extra_info) };
      });
    } catch (e) { return []; }
  }
  now(type: string): number { try { var l = this.a.getCurrentStreamInfo().filter(function (t: any) { return t.type === type; }); return l.length ? l[0].index : -1; } catch (e) { return -1; } }
  /** Where the television names no language, the stream's own table does: both list the tracks in one order. */
  audio(): Track[] {
    var l = this.list("AUDIO"), f = this.found;
    if (f && f.audio.length === l.length) l.forEach(function (t, i) { if (!t.label) t.label = langName(f!.audio[i].lang); });
    return l;
  }
  audioNow(): number { return this.now("AUDIO"); }
  about(): string {
    try { return "now=" + this.now("AUDIO") + (this.found ? " pmt=" + this.found.audio.map(function (x) { return x.lang; }).join(",") : "") + " " + this.a.getTotalTrackInfo().filter(function (t: any) { return t.type === "AUDIO"; }).map(function (t: any) { return t.index + ":" + t.extra_info; }).join(" "); } catch (e) { return String((e as any).name || e); }
  }
  fail = "";
  setAudio(id: number): void {
    var a = this.a, self = this;
    this.fail = "";
    var pick = function (): void { try { a.setSelectTrack("AUDIO", id); } catch (e) { self.fail = String((e as any).name || e); } };
    pick();
    // some televisions take the choice only when the picture stands for a moment
    setTimeout(function () { if (self.obj && !self.st && self.now("AUDIO") !== id) { try { a.pause(); pick(); a.play(); } catch (e) { self.fail = String((e as any).name || e); } } }, 900);
  }
  subs(): Track[] { return this.list("TEXT"); }
  subNow(): number { return this.now("TEXT"); }
  setSub(id: number): void { try { this.a.setSilentSubtitle(id < 0); if (id >= 0) this.a.setSelectTrack("TEXT", id); } catch (e) { /* unsupported */ } }
}

export function script(src: string): Promise<void> {
  return new Promise(function (ok, bad) {
    var old = document.querySelector('script[data-src="' + src + '"]');
    if (old) { ok(); return; }
    var s = document.createElement("script");
    s.src = src;
    s.onload = function () { s.setAttribute("data-src", src); ok(); };
    s.onerror = function () { bad(new Error("script")); };
    document.head.appendChild(s);
  });
}

export function make(kind: Kind, v: HTMLVideoElement): Engine {
  return kind === "hls" ? new Hls(v) : kind === "ts" ? new Ts(v) : kind === "dash" ? new Dash(v) : kind === "avplay" ? new Avplay(v) : new Native(v);
}
