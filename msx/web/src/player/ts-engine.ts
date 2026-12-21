import { PlayerEngine } from "./engine";
import { NativeEngine } from "./native-engine";

export class TsEngine implements PlayerEngine {
  name = "ts";
  video: HTMLVideoElement | null = null;
  player: any = null;
  fallback = new NativeEngine();

  attach(video: HTMLVideoElement): void {
    this.video = video;
    this.fallback.attach(video);
  }

  load(url: string): Promise<void> {
    var self = this;
    return import("mpegts.js").then(function (mod: any) {
      var mpegts = mod.default || mod;
      if (!mpegts || !mpegts.isSupported || !mpegts.isSupported()) return self.fallback.load(url);
      if (self.player) { try { self.player.destroy(); } catch (e) { /* */ } }
      self.player = mpegts.createPlayer({ type: "mpegts", isLive: true, url: url }, { enableWorker: false, lazyLoad: true });
      self.player.attachMediaElement(self.video);
      self.player.load();
      return Promise.resolve();
    }).catch(function () {
      return self.fallback.load(url);
    });
  }

  play(): void {
    if (this.player && this.player.play) this.player.play();
    else if (this.video) this.video.play();
  }
  pause(): void {
    if (this.player && this.player.pause) this.player.pause();
    else if (this.video) this.video.pause();
  }
  seek(seconds: number): void { this.fallback.seek(seconds); }
  currentTime(): number { return this.fallback.currentTime(); }
  duration(): number { return this.fallback.duration(); }
  destroy(): void {
    if (this.player) { try { this.player.destroy(); } catch (e) { /* */ } this.player = null; }
    this.fallback.destroy();
  }
  audioTracks(): { id: number; label: string }[] { return this.fallback.audioTracks(); }
  setAudio(id: number): void { this.fallback.setAudio(id); }
}
