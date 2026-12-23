// Every way this page can play a stream. "auto" walks through the suitable ones until a picture appears.
import { S } from "../app/state";
import { relayNow, getTicket } from "../data/net";

export interface Track { id: number; label: string }
export interface Engine {
  name: string;
  start(url: string, live: boolean): Promise<void>;
  destroy(): void;
  audio(): Track[]; audioNow(): number; setAudio(id: number): void;
  subs(): Track[]; subNow(): number; setSub(id: number): void;
  levels(): Track[]; levelNow(): number; setLevel(id: number): void;
  onFatal: (msg: string) => void;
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
export function isTv(): boolean { return /tizen|web0?s|smart-?tv|hbbtv|netcast|viera|vidaa/i.test(navigator.userAgent); }

export function order(url: string, choice: string): Kind[] {
  var k = kindOf(url);
  var auto: Kind[] = [];
  if (hasAvplay()) auto.push("avplay");
  if (k === "hls") auto = auto.concat(isTv() && nativeHls() ? ["native", "hls"] : ["hls", "native"]);
  else if (k === "ts") auto = auto.concat(isTv() ? ["native", "ts", "hls"] : ["ts", "hls", "native"]);
  else if (k === "dash") auto = auto.concat(["dash", "native"]);
  else auto = auto.concat(["native", "hls"]);
  auto = auto.filter(function (x) { return x === "native" || x === "avplay" || mse(); });
  if (choice && choice !== "auto" && (choice !== "avplay" || hasAvplay())) return [choice as Kind].concat(auto.filter(function (x) { return x !== choice; }));
  return auto;
}

/** The address the page may really open: plain http inside an https page goes through the account's relay. */
export async function playable(url: string): Promise<string> {
  if (!/^https?:/.test(url)) return url;
  if (S.token) { await getTicket(); return location.origin + relayNow(url, true); }
  return url;
}

abstract class Base implements Engine {
  name = ""; v: HTMLVideoElement; onFatal = function (_m: string) { /* set by the player */ };
  constructor(v: HTMLVideoElement) { this.v = v; }
  abstract start(url: string, live: boolean): Promise<void>;
  destroy(): void { try { this.v.pause(); this.v.removeAttribute("src"); this.v.load(); } catch (e) { /* gone */ } }
  audio(): Track[] {
    var l = (this.v as any).audioTracks, o: Track[] = [];
    for (var i = 0; l && i < l.length; i++) o.push({ id: i, label: l[i].label || l[i].language || "" });
    return o;
  }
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
  start(url: string): Promise<void> { var r = this.ready(20000); this.v.src = url; this.v.load(); return r; }
}

class Hls extends Base {
  name = "hls"; h: any = null;
  async start(url: string, live: boolean): Promise<void> {
    var H: any = (await import("hls.js"))["default"];
    if (!H.isSupported()) throw new Error("no MSE");
    var self = this;
    var h = this.h = new H({ enableWorker: !isTv(), maxBufferLength: S.settings.buffer, maxMaxBufferLength: S.settings.buffer * 3, backBufferLength: 30, liveSyncDurationCount: 3 });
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
  audio(): Track[] { return this.h ? this.h.audioTracks.map(function (t: any, i: number) { return { id: i, label: t.name || t.lang || "" }; }) : []; }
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
  name = "ts"; p: any = null;
  async start(url: string, live: boolean): Promise<void> {
    var m: any = await import("mpegts.js");
    m = m["default"] || m;
    if (!m.isSupported()) throw new Error("no MSE");
    var self = this, up = false;
    var p = this.p = m.createPlayer({ type: "mpegts", isLive: live, url: url }, { enableWorker: false, enableStashBuffer: true, stashInitialSize: 384 * 1024, lazyLoad: false, autoCleanupSourceBuffer: true, liveBufferLatencyChasing: false });
    var wait = this.ready(25000);
    var first = new Promise<void>(function (_ok, bad) {
      p.on(m.Events.ERROR, function (t: any, d: any) { if (up) self.onFatal(t + " " + d); else bad(new Error(t + " " + d)); });
      p.on(m.Events.LOADING_COMPLETE, function () { if (up && live) self.onFatal("ended"); });
    });
    p.attachMediaElement(this.v);
    p.load();
    await Promise.race([wait, first]);
    up = true;
  }
  destroy(): void { if (this.p) { try { this.p.destroy(); } catch (e) { /* half-open */ } } this.p = null; super.destroy(); }
}

class Dash extends Base {
  name = "dash"; p: any = null;
  async start(url: string): Promise<void> {
    await script("/tv/vendor/dash.js");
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
  start(url: string): Promise<void> {
    var a = this.a, self = this;
    var o = this.obj = document.createElement("object");
    o.setAttribute("type", "application/avplayer");
    o.className = "avplay";
    this.v.parentNode!.insertBefore(o, this.v);
    return new Promise(function (ok, bad) {
      var up = false;
      a.open(url);
      a.setDisplayRect(0, 0, 1920, 1080);
      a.setListener({ onerror: function (e: any) { if (up) self.onFatal(String(e)); else bad(new Error(String(e))); }, onstreamcompleted: function () { self.onFatal("ended"); } });
      a.prepareAsync(function () { up = true; a.play(); ok(); }, function (e: any) { bad(new Error(String((e && e.name) || e))); });
    });
  }
  destroy(): void { try { this.a.stop(); this.a.close(); } catch (e) { /* not open */ } if (this.obj && this.obj.parentNode) this.obj.parentNode.removeChild(this.obj); this.obj = null; }
  list(type: string): Track[] {
    try {
      return this.a.getTotalTrackInfo().filter(function (t: any) { return t.type === type; }).map(function (t: any) {
        var x: any = {}; try { x = JSON.parse(t.extra_info); } catch (e) { x = {}; }
        return { id: t.index, label: x.language || x.track_lang || "" };
      });
    } catch (e) { return []; }
  }
  now(type: string): number { try { var l = this.a.getCurrentStreamInfo().filter(function (t: any) { return t.type === type; }); return l.length ? l[0].index : -1; } catch (e) { return -1; } }
  audio(): Track[] { return this.list("AUDIO"); }
  audioNow(): number { return this.now("AUDIO"); }
  setAudio(id: number): void { try { this.a.setSelectTrack("AUDIO", id); } catch (e) { /* unsupported */ } }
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
