import { describe, it, expect, vi, afterEach } from "vitest";
import * as c from "../src/account/crypto";

const real = globalThis.crypto;
if (!(globalThis as any).window) (globalThis as any).window = globalThis;

/** An http page: random numbers work, subtle does not exist. */
function plainHttp() {
  vi.stubGlobal("crypto", { getRandomValues: (a: any) => real.getRandomValues(a) });
}
afterEach(() => { vi.unstubAllGlobals(); });

const password = "secret-pass-1";
const dataKey = c.unb64u("zwed8v9A3Olk9dpniFxy0T2eXt-l0NWz0n0WAcJGIAU");
const keySalt = "fEySBGAdQRbcFybleHZ6Xw";
const wrappedByPassword = "nkif7fhTBEgZ5z751ElpCp1DZJpkrNU4K-fOrqCePbhRJqwDKWafUQUQ_ne6IF2g7YX-I-we1PkRyti2";
const secret = "PIfktOgAIkal6L1PNd3iJoapaReieFXb0-Whzu96sY0VrRPEAi5odTRQ_SkXTb4_2w74nMeB2bgU5mopsvklqs2-F7kx-89d2w";

describe("crypto without Web Crypto (http)", () => {
  it("opens what Android and the site sealed", async () => {
    plainHttp();
    expect((globalThis.crypto as any).subtle).toBeUndefined();
    expect(Array.from(await c.unlockWithPassword(keySalt, wrappedByPassword, password))).toEqual(Array.from(dataKey));
    expect(await c.decryptSecret(dataKey, secret)).toBe('{"password":"p@ss","mac":"00:1A:79:00:00:01"}');
  }, 60000);

  it("rejects a wrong password", async () => {
    plainHttp();
    await expect(c.unlockWithPassword(keySalt, wrappedByPassword, "wrong-pass")).rejects.toThrow();
  }, 60000);

  it("seals what Web Crypto opens, and the other way round", async () => {
    const byWeb = await c.encryptSecret(dataKey, "привет");
    plainHttp();
    const bySoft = await c.encryptSecret(dataKey, "мир".repeat(5000));
    expect(await c.decryptSecret(dataKey, byWeb)).toBe("привет");
    const hash = await c.sha256Hex("profA|srcB");
    vi.unstubAllGlobals();
    expect(await c.decryptSecret(dataKey, bySoft)).toBe("мир".repeat(5000));
    expect(await c.sha256Hex("profA|srcB")).toBe(hash);
  });

  it("takes over a key sent by a phone (QR sign-in)", async () => {
    plainHttp();
    const tv = await c.newDeviceKeys();
    vi.unstubAllGlobals();
    // what the phone does, as AccountCrypto.kt: ephPub | iv | GCM(HKDF(ECDH), dataKey)
    const s = real.subtle, P = { name: "ECDH", namedCurve: "P-256" };
    const tvPub = await s.importKey("raw", c.unb64u(tv.pub) as any, P, false, []);
    const eph: any = await s.generateKey(P, false, ["deriveBits"]);
    const shared = await s.deriveBits({ name: "ECDH", public: tvPub }, eph.privateKey, 256);
    const mac = async (k: any, d: any) => new Uint8Array(await s.sign("HMAC", await s.importKey("raw", k, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]), d));
    const prk = await mac(new Uint8Array(32), shared);
    const okm = await mac(prk, new Uint8Array([...new TextEncoder().encode("yai-key-transfer-v1"), 1]));
    const iv = real.getRandomValues(new Uint8Array(12));
    const sealed = new Uint8Array(await s.encrypt({ name: "AES-GCM", iv }, await s.importKey("raw", okm, "AES-GCM", false, ["encrypt"]), dataKey as any));
    const ephRaw = new Uint8Array(await s.exportKey("raw", eph.publicKey));
    const wrapped = c.b64u(new Uint8Array([...ephRaw, ...iv, ...sealed]));
    plainHttp();
    expect(Array.from(await c.unwrapOnDevice(tv.priv, wrapped))).toEqual(Array.from(dataKey));
  });
});
