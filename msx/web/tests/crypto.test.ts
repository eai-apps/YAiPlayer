import { describe, it, expect } from "vitest";
import { unlockWithPassword, unlockWithRecovery, decryptSecret, favoriteRecordId } from "../src/account/crypto";

const password = "secret-pass-1";
const recovery = "ABCD-EFGH-JKLM-NPQR-STUV-WXYZ";
const dataKeyB64 = "zwed8v9A3Olk9dpniFxy0T2eXt-l0NWz0n0WAcJGIAU";
const keySalt = "fEySBGAdQRbcFybleHZ6Xw";
const wrappedByPassword = "nkif7fhTBEgZ5z751ElpCp1DZJpkrNU4K-fOrqCePbhRJqwDKWafUQUQ_ne6IF2g7YX-I-we1PkRyti2";
const wrappedByRecovery = "htiKKpZRcdoFd6ofLqbVkOitIuxmeNJ4amhCOYrz32CIPbZcqEBRwSfi9GPjjDL8MVv4oQJ8paWqhDnFcEH17w4Tc_YLmE67Sao88g";
const secret = "PIfktOgAIkal6L1PNd3iJoapaReieFXb0-Whzu96sY0VrRPEAi5odTRQ_SkXTb4_2w74nMeB2bgU5mopsvklqs2-F7kx-89d2w";

function b64uToBytes(s: string): Uint8Array {
  const t = s.replace(/-/g, "+").replace(/_/g, "/");
  const bin = atob(t + "===".slice((t.length + 3) % 4));
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

describe("crypto vectors from Android", () => {
  it("opens site wraps", async () => {
    const dk = await unlockWithPassword(keySalt, wrappedByPassword, password);
    expect(Buffer.from(dk).equals(Buffer.from(b64uToBytes(dataKeyB64)))).toBe(true);
    const dk2 = await unlockWithRecovery(wrappedByRecovery, recovery.toLowerCase().replace(/-/g, " "));
    expect(Buffer.from(dk2).equals(Buffer.from(b64uToBytes(dataKeyB64)))).toBe(true);
  });

  it("opens site secret", async () => {
    const dk = b64uToBytes(dataKeyB64);
    const json = await decryptSecret(dk, secret);
    expect(json).toBe('{"password":"p@ss","mac":"00:1A:79:00:00:01"}');
  });

  it("builds favorite record id from sha of profile|source", async () => {
    const id = await favoriteRecordId("profA", "srcB");
    expect(id.indexOf("fav_")).toBe(0);
    expect(id.length).toBe(4 + 32);
  });
});
