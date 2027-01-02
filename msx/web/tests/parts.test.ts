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
import { logoUrl } from "../src/data/portal";
import { plan, World } from "../src/player/engines";
it("a portal names only the logo file", () => {
  expect(logoUrl("http://h/stalker_portal/c/", "212.png")).toBe("http://h/stalker_portal/misc/logos/320/212.png");
  expect(logoUrl("http://h:8080/c/", "/a/b.png")).toBe("http://h:8080/a/b.png");
  expect(logoUrl("http://h/c/", "http://x/y.png")).toBe("http://x/y.png");
  expect(logoUrl("http://h/c/", "")).toBe("");
});
it("an iPhone gets its own HLS player first", () => {
  const w: World = { video: false, tv: false, avplay: false, mse: true, hls: true, https: false, token: true, gw: false, ios: true };
  expect(plan(["http://h/a/index.m3u8"], true, "auto", w, true)[0].kind).toBe("native");
});
