import { describe, it, expect } from "vitest";
import fs from "node:fs";
import path from "node:path";

describe("msx json", () => {
  it("validates start and menu", () => {
    const start = JSON.parse(fs.readFileSync(path.join(__dirname, "..", "..", "start", "start.json"), "utf8"));
    const menu = JSON.parse(fs.readFileSync(path.join(__dirname, "..", "..", "start", "menu.json"), "utf8"));
    expect(start.name).toBe("YAiPlayer");
    expect(start.parameter.indexOf("content:")).toBe(0);
    const items = menu.menu[0].data.items;
    expect(items[0].action.indexOf("link:")).toBe(0);
    expect(items[1].action).toContain("#/diag");
    expect(items[2].action).toBe("cleaning");
  });
});
