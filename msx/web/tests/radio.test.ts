import { describe, it, expect } from "vitest";
import { stations } from "../src/player/radio";

describe("radio stations", () => {
  const raw = [
    { stationuuid: "1", name: "One", url: "http://a/1", bitrate: 64 },
    { stationuuid: "2", name: "one ", url: "https://a/2", bitrate: 128 },
    { stationuuid: "3", name: "Bad", url: "rtsp://a/3" },
    { stationuuid: "4", name: "Two", url_resolved: "http://a/4" }
  ];
  it("keeps one of a name, the better one, and only what a browser plays", () => {
    expect(stations(raw, false, 80).map((s) => s.id)).toEqual(["2", "4"]);
    expect(stations(raw, true, 80).map((s) => s.id)).toEqual(["2"]);
  });
});

describe("radio in the widget", () => {
  it("plays with Samsung's player and lets it go at stop", async () => {
    const log: string[] = [];
    (globalThis as any).window = { webapis: { avplay: {
      open: () => log.push("open"), setBufferingParam: (_a: string, _b: string, n: number) => log.push("buf " + n), setListener: () => log.push("listen"),
      prepareAsync: (ok: () => void) => ok(), play: () => log.push("play"), stop: () => log.push("stop"), close: () => log.push("close") } } };
    const r = await import("../src/player/radio");
    r.playStation({ id: "1", name: "One", url: "http://a/1", icon: "", country: "", cc: "", bitrate: 0, clicks: 0 });
    expect([r.now.state, r.radioOn()]).toEqual(["play", true]);
    r.stopRadio();
    expect([r.now.state, r.radioOn()]).toEqual(["stop", false]);
    expect(log).toEqual(["open", "buf 1", "listen", "play", "stop", "close"]);
    delete (globalThis as any).window;
  });
});
