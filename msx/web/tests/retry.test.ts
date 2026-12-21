import { describe, it, expect } from "vitest";
import { nextRetryDelay, shouldRetry, createRetry } from "../src/player/retry";

describe("retry", () => {
  it("backs off and stops after max", () => {
    expect(nextRetryDelay(0)).toBe(500);
    expect(nextRetryDelay(1)).toBe(1500);
    expect(nextRetryDelay(2)).toBe(3500);
    const r = createRetry(3);
    expect(shouldRetry(r.attempt, r.max)).toBe(true);
    expect(shouldRetry(3, 3)).toBe(false);
  });
});
