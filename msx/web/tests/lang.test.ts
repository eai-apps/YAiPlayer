import { describe, it, expect } from "vitest";
import { langName, extraLang } from "../src/player/lang";

describe("track languages", () => {
  it("names what streams write", () => {
    expect(["rus", "ukr", "eng", "ger", "und", "", "xyz"].map(langName)).toEqual(["Русский", "Українська", "English", "Deutsch", "", "", "XYZ"]);
    expect([extraLang('{"track_lang":"rus "}'), extraLang('{"language":"en-US"}'), extraLang("broken")]).toEqual(["Русский", "English", ""]);
  });
});
