// Web Crypto is switched off by browsers on plain http pages. The same primitives in JavaScript,
// loaded only there; bytes are identical to Web Crypto (tests/soft-crypto.test.ts).
import { Pbkdf2HmacSha256, AES_GCM, Sha256, HmacSha256 } from "asmcrypto.js";
import { ec as EC } from "elliptic";

export function pbkdf2(password: Uint8Array, salt: Uint8Array, iterations: number): Uint8Array {
  return Pbkdf2HmacSha256(password, salt, iterations, 32);
}

// asm.js keeps one shared heap: results are copied out before the next call.
export function gcmSeal(key: Uint8Array, iv: Uint8Array, plain: Uint8Array): Uint8Array {
  return new Uint8Array(AES_GCM.encrypt(plain, key, iv));
}

export function gcmOpen(key: Uint8Array, iv: Uint8Array, data: Uint8Array): Uint8Array {
  return new Uint8Array(AES_GCM.decrypt(data, key, iv));
}

export function sha256(data: Uint8Array): Uint8Array {
  return new Uint8Array(new Sha256().process(data).finish().result as Uint8Array);
}

export function hmacSha256(key: Uint8Array, data: Uint8Array): Uint8Array {
  return new Uint8Array(new HmacSha256(key).process(data).finish().result as Uint8Array);
}

function curve() { return new EC("p256"); }

export function ecdhKeys(random: (n: number) => Uint8Array): { pub: Uint8Array; priv: any } {
  var kp = curve().genKeyPair({ entropy: random(32) as any });
  return { pub: new Uint8Array(kp.getPublic(false, "array") as any), priv: kp };
}

/** The shared X coordinate, 32 bytes, as Web Crypto deriveBits returns it. Throws on a point off the curve. */
export function ecdhShared(priv: any, peer: Uint8Array): Uint8Array {
  var point = curve().keyFromPublic(peer as any).getPublic();
  if (!point.validate()) throw new Error("bad public key");
  return new Uint8Array(priv.derive(point).toArray("be", 32));
}
