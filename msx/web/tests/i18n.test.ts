import { describe, it, expect } from "vitest";
import fs from "node:fs";
import path from "node:path";
import { UK } from "../src/app/uk";
import { deviceLang } from "../src/app/i18n";

const walk = (d: string): string[] => fs.readdirSync(d, { withFileTypes: true }).flatMap((e) => e.isDirectory() ? walk(path.join(d, e.name)) : e.name.endsWith(".ts") ? [path.join(d, e.name)] : []);

describe("languages", () => {
  it("follow the television's menu", () => {
    expect(["ru-RU", "uk-UA", "de-DE", "en-GB", "fr-FR"].map((c) => deviceLang(c))).toEqual(["ru", "uk", "de", "en", "en"]);
  });
  it("have Ukrainian for every line without its own fourth word", () => {
    const missing: string[] = [];
    for (const f of walk(path.resolve(__dirname, "../src"))) {
      const s = fs.readFileSync(f, "utf8"), str = '"(?:[^"\\\\]|\\\\.)*"';
      for (const m of s.matchAll(new RegExp("(?<![\\w.])L\\(\\s*(" + str + ")\\s*,\\s*" + str + "\\s*,\\s*" + str + "\\s*\\)", "g"))) if (!UK[JSON.parse(m[1])]) missing.push(JSON.parse(m[1]));
    }
    expect(missing).toEqual([]);
  });
});
