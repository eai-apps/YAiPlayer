import { PlayerEngine } from "./engine";
import { NativeEngine } from "./native-engine";

export class HlsEngine implements PlayerEngine {
  name = "hls";
  video: HTMLVideoElement | null = null;
  hls: any = null;
  fallback = new NativeEngine();

  attach(video: HTMLVideoElement): void {
    this.video = video;
    this.fallback.attach(video);
  }

  load(url: string): Promise<void> {
    var self = this;
    return import("hls.js").then(function (mod: any) {
      var Hls = mod.default || mod;
      if (!Hls || !Hls.isSupported || !Hls.isSupported()) return self.fallback.load(url);
      if (self.hls) { try { self.hls.destroy(); } catch (e) { /* */ } }
      self.hls = new Hls({ enableWorker: false, maxBufferLength: 20 });
      return new Promise<void>(function (resolve, reject) {
        self.hls.on(Hls.Events.MANIFEST_PARSED, function () { resolve(); });
        self.hls.on(Hls.Events.ERROR, function (_e: any, data: any) {
          if (data && data.fatal) reject(new Error(data.type || "hls error"));
        });
        self.hls.loadSource(url);
        self.hls.attachMedia(self.video);
      });
    }).catch(function () {
      return self.fallback.load(url);
    });
  }

  play(): void { if (this.video) this.video.play(); }
  pause(): void { if (this.video) this.video.pause(); }
  seek(seconds: number): void { this.fallback.seek(seconds); }
  currentTime(): number { return this.fallback.currentTime(); }
  duration(): number { return this.fallback.duration(); }
  destroy(): void {
    if (this.hls) { try { this.hls.destroy(); } catch (e) { /* */ } this.hls = null; }
    this.fallback.destroy();
  }
  audioTracks(): { id: number; label: string }[] {
    if (this.hls && this.hls.audioTracks) {
      var out: { id: number; label: string }[] = [];
      for (var i = 0; i < this.hls.audioTracks.length; i++) {
        var t = this.hls.audioTracks[i];
        out.push({ id: i, label: t.name || t.lang || ("Дорожка " + (i + 1)) });
      }
      return out;
    }
    return this.fallback.audioTracks();
  }
  setAudio(id: number): void {
    if (this.hls) this.hls.audioTrack = id;
    else this.fallback.setAudio(id);
  }
}
