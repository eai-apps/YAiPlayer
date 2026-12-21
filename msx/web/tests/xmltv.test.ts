import { describe, it, expect } from "vitest";
import fs from "node:fs";
import path from "node:path";
import { parseXmltv, parseXmltvStream, clipWindow } from "../src/data/xmltv";

describe("xmltv", () => {
  it("parses programmes", () => {
    const raw = fs.readFileSync(path.join(__dirname, "fixtures", "sample.xmltv"), "utf8");
    const list = parseXmltv(raw);
    expect(list.length).toBe(2);
    expect(list[0].title).toBe("Morning News");
    expect(list[0].channel).toBe("one");
  });

  it("clips the window", () => {
    const now = Date.parse("2026-12-21T10:30:00Z");
    const list = parseXmltv(fs.readFileSync(path.join(__dirname, "fixtures", "sample.xmltv"), "utf8"));
    const clipped = clipWindow(list, now, 0);
    expect(clipped.length).toBe(2);
  });

  it("skips broken xmltv without throwing", () => {
    const list = parseXmltvStream("<tv><programme start=");
    expect(list.length).toBe(0);
  });
});
