import { describe, it, expect } from "vitest";
import { pickNext, FocusRect } from "../src/input/focus-engine";

function r(id: string, l: number, t: number): FocusRect {
  return { id, left: l, top: t, right: l + 40, bottom: t + 20, el: {} as HTMLElement };
}

describe("focus engine", () => {
  const items = [r("a", 0, 0), r("b", 80, 0), r("c", 0, 50), r("d", 80, 50)];
  it("moves right and down by geometry", () => {
    expect(pickNext(items, "a", "right")!.id).toBe("b");
    expect(pickNext(items, "a", "down")!.id).toBe("c");
    expect(pickNext(items, "d", "left")!.id).toBe("c");
    expect(pickNext(items, "d", "up")!.id).toBe("b");
  });
});
