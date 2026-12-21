import { describe, it, expect } from "vitest";
import { mergeRecords } from "../src/account/sync";
import { mergeFavorites } from "../src/account/favorites";
import { toRecord, fingerprint } from "../src/account/records";

describe("sync merge", () => {
  it("prefers higher rev and records conflicts", () => {
    const local = [{ id: "1", rev: 1, updatedAt: 10, payload: { n: 1 } }];
    const remote = [{ id: "1", rev: 2, updatedAt: 11, payload: { n: 2 } }, { id: "2", rev: 1, updatedAt: 1, payload: {} }];
    const r = mergeRecords(local, remote);
    expect(r.merged.length).toBe(2);
    const one = r.merged.filter((x) => x.id === "1")[0];
    expect(one.rev).toBe(2);
  });

  it("merges favorites by key", () => {
    const a = [{ t: "LIVE", name: "A", at: 1, rid: "1" }];
    const b = [{ t: "LIVE", name: "A", at: 5, rid: "1" }, { t: "LIVE", name: "B", at: 2, rid: "2" }];
    const m = mergeFavorites(a, b);
    expect(m.length).toBe(2);
    expect(m[0].name).toBe("A");
  });

  it("keeps m3u url in secret", () => {
    const rec = toRecord({ id: "1", type: "m3u", name: "PL", url: "https://x.example/get?token=T" })!;
    expect((rec.data as any).url).toBeUndefined();
    expect(rec.secret.url).toContain("token=T");
    expect(fingerprint({ id: "1", type: "xtream", name: "x", url: "u", password: "1" })).not.toBe(
      fingerprint({ id: "1", type: "xtream", name: "x", url: "u", password: "2" })
    );
  });
});
