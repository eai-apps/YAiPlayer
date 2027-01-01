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
