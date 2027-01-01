import { describe, it, expect, vi, beforeEach } from "vitest";
import { part } from "../src/app/parts";

const store: Record<string, string> = {};
const reload = vi.fn();
beforeEach(function () {
  for (const k in store) delete store[k];
  reload.mockReset();
  vi.stubGlobal("sessionStorage", { getItem: (k: string) => store[k] ?? null, setItem: (k: string, v: string) => { store[k] = v; } });
  vi.stubGlobal("location", { pathname: "/tv/", reload });
});

describe("a part of the player that is gone", function () {
  it("starts the pages anew, once", async function () {
    vi.stubGlobal("fetch", () => Promise.resolve({ ok: true }));
    part(Promise.reject(new Error("gone")));
    await new Promise((r) => setTimeout(r, 10));
    expect(reload).toHaveBeenCalledTimes(1);
    await expect(part(Promise.reject(new Error("gone")))).rejects.toThrow("gone");
    expect(reload).toHaveBeenCalledTimes(1);
  });
  it("keeps the player when there is no network", async function () {
    vi.stubGlobal("fetch", () => Promise.reject(new Error("offline")));
    await expect(part(Promise.reject(new Error("gone")))).rejects.toThrow("gone");
    expect(reload).not.toHaveBeenCalled();
  });
});
