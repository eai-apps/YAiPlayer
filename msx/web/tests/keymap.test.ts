import { describe, it, expect } from "vitest";
import { mapKey } from "../src/input/keymap";

describe("keymap", () => {
  it("maps arrows, ok, tizen back, colors, media, digits", () => {
    expect(mapKey({ keyCode: 37 })!.action).toBe("left");
    expect(mapKey({ keyCode: 13 })!.action).toBe("ok");
    expect(mapKey({ keyCode: 10009 })!.action).toBe("back");
    expect(mapKey({ keyCode: 461 })!.action).toBe("back");
    expect(mapKey({ keyCode: 403 })!.action).toBe("red");
    expect(mapKey({ keyCode: 415 })!.action).toBe("play");
    expect(mapKey({ keyCode: 417 })!.action).toBe("ff");
    expect(mapKey({ keyCode: 49 })!.digit).toBe(1);
    expect(mapKey({ keyCode: 166 })!.action).toBe("chup");
    expect(mapKey({ keyCode: 89, key: "y" })).toBe(null);
    expect(mapKey({ keyCode: 90, key: "z" })).toBe(null);
    expect(mapKey({ keyCode: 89, key: "MediaRewind" })!.action).toBe("rw");
  });
});
