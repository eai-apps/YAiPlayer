import { describe, it, expect } from "vitest";
import { outsideMsx } from "../src/platform/gate";

const pc = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/130 Safari/537.36";
const tizen = "Mozilla/5.0 (SMART-TV; LINUX; Tizen 5.0) AppleWebKit/537.36 TV Safari/537.36";
const lg = "Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36 Chrome/68";
const vidaa = "Mozilla/5.0 (Linux; VIDAA) AppleWebKit/537.36";

describe("note for a computer browser", () => {
  it("is shown on a PC that opened the address by hand", () => {
    expect(outsideMsx(pc, "yai-msx.pages.dev", "", false)).toBe(true);
    expect(outsideMsx(pc, "yai-msx.pages.dev", "?msx=10", false)).toBe(true);
  });
  it("is not shown from the MSX menu, with the service mark, or once remembered", () => {
    expect(outsideMsx(pc, "yai-msx.pages.dev", "?msx=1", false)).toBe(false);
    expect(outsideMsx(pc, "yai-msx.pages.dev", "?service=1", false)).toBe(false);
    expect(outsideMsx(pc, "yai-msx.pages.dev", "", true)).toBe(false);
  });
  it("is not shown on iPhone and iPad", () => {
    const phone = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148";
    const pad = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 Version/18.0 Safari/605.1.15";
    expect(outsideMsx(phone, "yai-msx.pages.dev", "", false)).toBe(false);
    expect(outsideMsx(pad, "yai-msx.pages.dev", "", false, 5)).toBe(false);
    expect(outsideMsx(pad, "yai-msx.pages.dev", "", false, 0)).toBe(true);
  });
  it("is not shown on televisions even without the mark", () => {
    for (const ua of [tizen, lg, vidaa]) expect(outsideMsx(ua, "yai-msx.pages.dev", "", false)).toBe(false);
  });
});
