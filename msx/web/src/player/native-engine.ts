import { PlayerEngine } from "./engine";

export class NativeEngine implements PlayerEngine {
  name = "native";
  video: HTMLVideoElement | null = null;

  attach(video: HTMLVideoElement): void { this.video = video; }

  load(url: string): Promise<void> {
    var v = this.video;
    if (!v) return Promise.reject(new Error("no video"));
    var videoEl: HTMLVideoElement = v;
    videoEl.src = url;
    return new Promise(function (resolve, reject) {
      var ok = function () { cleanup(); resolve(); };
      var bad = function () { cleanup(); reject(new Error("native load failed")); };
      function cleanup() {
        videoEl.removeEventListener("loadedmetadata", ok);
        videoEl.removeEventListener("error", bad);
      }
      videoEl.addEventListener("loadedmetadata", ok);
      videoEl.addEventListener("error", bad);
      videoEl.load();
    });
  }

  play(): void { if (this.video) this.video.play(); }
  pause(): void { if (this.video) this.video.pause(); }
  seek(seconds: number): void {
    if (!this.video) return;
    var t = this.video.currentTime + seconds;
    if (t < 0) t = 0;
    this.video.currentTime = t;
  }
  currentTime(): number { return this.video ? this.video.currentTime : 0; }
  duration(): number { return this.video && isFinite(this.video.duration) ? this.video.duration : 0; }
  destroy(): void {
    if (!this.video) return;
    this.video.pause();
    this.video.removeAttribute("src");
    this.video.load();
  }
  audioTracks(): { id: number; label: string }[] {
    var v: any = this.video;
    var out: { id: number; label: string }[] = [];
    if (v && v.audioTracks) {
      for (var i = 0; i < v.audioTracks.length; i++) {
        out.push({ id: i, label: v.audioTracks[i].label || v.audioTracks[i].language || ("Дорожка " + (i + 1)) });
      }
    }
    return out;
  }
  setAudio(id: number): void {
    var v: any = this.video;
    if (!v || !v.audioTracks) return;
    for (var i = 0; i < v.audioTracks.length; i++) v.audioTracks[i].enabled = i === id;
  }
}
