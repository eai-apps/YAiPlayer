export interface PlayerEngine {
  name: string;
  attach(video: HTMLVideoElement): void;
  load(url: string): Promise<void>;
  play(): void;
  pause(): void;
  seek(seconds: number): void;
  currentTime(): number;
  duration(): number;
  destroy(): void;
  audioTracks(): { id: number; label: string }[];
  setAudio(id: number): void;
}
