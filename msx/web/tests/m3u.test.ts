import { describe, it, expect } from "vitest";
import fs from "node:fs";
import path from "node:path";
import { parseM3u } from "../src/data/m3u";

describe("m3u", () => {
  it("parses dirty playlist with BOM, CRLF, EXTGRP, tvg attrs and duplicates", () => {
    const raw = "\uFEFF" + fs.readFileSync(path.join(__dirname, "fixtures", "dirty.m3u"), "utf8").replace(/\n/g, "\r\n");
    const pl = parseM3u(raw);
    expect(pl.epgUrl).toContain("xmltv");
    expect(pl.channels.length).toBe(3);
    expect(pl.channels[0].tvgId).toBe("one");
    expect(pl.channels[1].group).toBe("Movies");
  });
});
